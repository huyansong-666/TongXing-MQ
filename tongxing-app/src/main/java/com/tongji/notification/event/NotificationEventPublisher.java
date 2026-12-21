package com.tongji.notification.event;

import com.tongji.common.event.bus.MiniMQEventProperties;
import com.tongji.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 通知事件生产者：只负责把事件写进 Outbox，不直接访问 broker。
 *
 * <p>分区键统一用接收者 ID，保证同一个用户收到的通知按发生顺序投递；
 * 不同用户之间没有顺序要求。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventPublisher {

    private final OutboxService outboxService;
    private final MiniMQEventProperties properties;

    /**
     * 关注通知。
     *
     * @param fromUserId 关注者
     * @param toUserId   被关注者
     * @param relationId 关系记录 ID，用于区分“取关后重新关注”
     */
    public void follow(long fromUserId, long toUserId, Long relationId) {
        if (fromUserId == toUserId) {
            return;
        }
        String dedup = "FOLLOW:" + fromUserId + ":" + toUserId + ":" + (relationId == null ? 0 : relationId);
        append(new NotificationEvent(UUID.randomUUID().toString(), "FOLLOW", toUserId, fromUserId,
                "USER", toUserId, "关注了你", dedup));
    }

    /**
     * 点赞通知。只在点赞状态真正翻转为“已点赞”时调用。
     *
     * @param postId  被点赞的知文
     * @param ownerId 知文作者
     * @param actorId 点赞者
     * @param eventId 计数事件 ID，天然唯一
     */
    public void like(long postId, long ownerId, long actorId, String eventId) {
        if (ownerId == actorId) {
            return;
        }
        String dedup = "LIKE:" + eventId;
        append(new NotificationEvent(UUID.randomUUID().toString(), "LIKE", ownerId, actorId,
                "POST", postId, "赞了你的知文", dedup));
    }

    /**
     * 评论 / 回复通知。
     *
     * @param postId     知文 ID
     * @param recipientId 接收者（楼主或被回复者）
     * @param actorId     评论者
     * @param commentId   评论 ID，作为幂等键的一部分
     * @param content    评论摘要
     * @param reply       是否为回复（影响文案）
     */
    public void comment(long postId, long recipientId, long actorId, long commentId,
                        String content, boolean reply) {
        if (recipientId == actorId) {
            return;
        }
        String dedup = "COMMENT:" + commentId + ":" + recipientId;
        String prefix = reply ? "回复了你的评论：" : "评论了你的知文：";
        append(new NotificationEvent(UUID.randomUUID().toString(), "COMMENT", recipientId, actorId,
                "POST", postId, prefix + safeText(content, 200), dedup));
    }

    private void append(NotificationEvent event) {
        outboxService.append(properties.getNotificationTopic(), "notify:" + event.recipientId(), event);
        if (log.isDebugEnabled()) {
            log.debug("通知事件写入 Outbox: type={}, recipient={}, dedup={}",
                    event.type(), event.recipientId(), event.dedupKey());
        }
    }

    private String safeText(String text, int max) {
        if (text == null) {
            return "";
        }
        String trimmed = text.replaceAll("\\s+", " ").trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
