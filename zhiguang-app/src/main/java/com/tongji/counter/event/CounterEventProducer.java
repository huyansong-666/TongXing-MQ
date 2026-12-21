package com.tongji.counter.event;

import java.util.List;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.scheduling.annotation.Scheduled;
import com.tongji.notification.listener.LikeNotificationWriter;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import com.tongji.common.event.bus.MiniMQEventProperties;
import com.tongji.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Bridges the Redis interaction journal to the SQL outbox after a real bitmap change. */
@Service
@RequiredArgsConstructor
public class CounterEventProducer {
    public static final String PENDING = "counter:pending-events";
    private static final DefaultRedisScript<Long> REMOVE_HEAD =
            new DefaultRedisScript<>("""
                    if redis.call('LINDEX', KEYS[1], 0) == ARGV[1] then
                      redis.call('LPOP', KEYS[1])
                      return 1
                    end
                    return 0
                    """, Long.class);

    private final OutboxService outboxService;
    private final MiniMQEventProperties properties;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;
    private final LikeNotificationWriter notifications;

    @Scheduled(fixedDelay = 250)
    public void relay() throws JsonProcessingException {
        for (int i = 0; i < 100; i++) {
            String payload = redis.opsForList().index(PENDING, 0);
            if (payload == null) return;
            CounterEvent event = json.readValue(payload, CounterEvent.class);
            transaction.executeWithoutResult(status -> {
                outboxService.append(properties.getCounterTopic(), event.getEntityId(), event);
                notifications.append(event);
            });
            redis.execute(REMOVE_HEAD, List.of(PENDING), payload);
        }
    }
}
