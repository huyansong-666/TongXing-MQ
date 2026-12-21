package com.tongji.notification.service;

import com.tongji.notification.event.NotificationEvent;
import com.tongji.notification.mapper.NotificationMapper;
import com.tongji.notification.model.Notification;
import com.tongji.notification.model.NotificationView;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 通知服务：消费侧落库 + 读侧分页。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationMapper notificationMapper;

    /**
     * 消费通知事件。
     *
     * <p>幂等由 {@code dedup_key} 唯一键保证：重复投递时 INSERT IGNORE 返回 0，
     * 不会产生第二条通知，也不会抛异常触发无意义的 NACK 重试。</p>
     *
     * @return true 表示真正插入了新通知
     */
    @Transactional
    public boolean handle(NotificationEvent event) {
        if (event == null || event.recipientId() <= 0 || event.dedupKey() == null) {
            log.warn("丢弃非法通知事件: {}", event);
            return false;
        }
        if (event.actorId() != null && event.actorId() == event.recipientId()) {
            // 自己关注/点赞/评论自己，不产生通知
            return false;
        }
        Notification notification = new Notification();
        notification.setRecipientId(event.recipientId());
        notification.setActorId(event.actorId());
        notification.setType(event.type());
        notification.setTargetType(event.targetType());
        notification.setTargetId(event.targetId());
        notification.setContent(event.content());
        notification.setDedupKey(event.dedupKey());
        notification.setIsRead(false);
        int inserted = notificationMapper.insertIgnore(notification);
        return inserted > 0;
    }

    /**
     * 系统消息：注册欢迎语等由系统直接产生，不经过 MQ。
     */
    public void createSystem(long recipientId, String content) {
        Notification notification = new Notification();
        notification.setRecipientId(recipientId);
        notification.setActorId(null);
        notification.setType("SYSTEM");
        notification.setTargetType(null);
        notification.setTargetId(null);
        notification.setContent(content);
        notification.setDedupKey("SYSTEM:WELCOME:" + recipientId);
        notification.setIsRead(false);
        notificationMapper.insertIgnore(notification);
    }

    @Transactional(readOnly = true)
    public NotificationPage list(long userId, int page, int size, boolean unreadOnly) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        int offset = (safePage - 1) * safeSize;
        List<NotificationView> items = notificationMapper.list(userId, unreadOnly, safeSize, offset);
        long total = notificationMapper.count(userId, unreadOnly);
        long unread = notificationMapper.countUnread(userId);
        boolean hasMore = (long) offset + items.size() < total;
        return new NotificationPage(items, safePage, safeSize, total, unread, hasMore);
    }

    @Transactional(readOnly = true)
    public long unreadCount(long userId) {
        return notificationMapper.countUnread(userId);
    }

    @Transactional
    public int markRead(long userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        // 防止一次请求携带过多 ID 撑爆 IN 列表
        List<Long> safeIds = ids.stream().filter(id -> id != null && id > 0).limit(100).toList();
        if (safeIds.isEmpty()) {
            return 0;
        }
        return notificationMapper.markRead(userId, safeIds);
    }

    @Transactional
    public int markAllRead(long userId) {
        return notificationMapper.markAllRead(userId);
    }

    /**
     * 通知分页结果。
     */
    public record NotificationPage(
            List<NotificationView> items,
            int page,
            int size,
            long total,
            long unreadCount,
            boolean hasMore) {
    }
}
