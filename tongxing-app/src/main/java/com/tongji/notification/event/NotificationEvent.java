package com.tongji.notification.event;

/**
 * 通知事件。
 *
 * <p>由业务侧写入 Outbox，经 MiniMQ 投递后由通知消费者落库。
 * {@code dedupKey} 是消费幂等键：同一条事件重复投递时，数据库唯一键会挡住第二次插入。</p>
 */
public record NotificationEvent(
        String eventId,
        String type,
        long recipientId,
        Long actorId,
        String targetType,
        Long targetId,
        String content,
        String dedupKey) {
}
