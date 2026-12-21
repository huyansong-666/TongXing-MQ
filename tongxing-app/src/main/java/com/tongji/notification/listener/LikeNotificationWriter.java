package com.tongji.notification.listener;

import com.tongji.counter.event.CounterEvent;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.notification.event.NotificationEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Writes the notification in the same SQL transaction as the counter outbox row. */
@Component
@RequiredArgsConstructor
public class LikeNotificationWriter {

    private final KnowPostMapper knowPostMapper;
    private final NotificationEventPublisher notificationEventPublisher;

    public void append(CounterEvent event) {
        if (event == null || event.getDelta() <= 0) {
            return;
        }
        if (!"knowpost".equals(event.getEntityType()) || !"like".equals(event.getMetric())) {
            return;
        }
        long postId;
        try {
            postId = Long.parseLong(event.getEntityId());
        } catch (NumberFormatException invalidPostId) {
            // Generic counter IDs can be strings; only numeric post IDs have an author.
            return;
        }
        Long ownerId = knowPostMapper.findOwnerId(postId);
        if (ownerId == null) {
            return;
        }
        notificationEventPublisher.like(postId, ownerId, event.getUserId(), event.getEventId());
    }
}
