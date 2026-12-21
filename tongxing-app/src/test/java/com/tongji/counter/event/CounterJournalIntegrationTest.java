package com.tongji.counter.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.service.impl.CounterServiceImpl;
import com.tongji.rank.service.RankingService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class CounterJournalIntegrationTest {
    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Test
    void duplicateRequestsRedeliveryAndRepeatedFlushProduceOneLike() throws Exception {
        var connection = new LettuceConnectionFactory(redis.getHost(), redis.getMappedPort(6379));
        checkJournal(connection);
    }

    static void checkJournal(LettuceConnectionFactory connection) throws Exception {
        connection.afterPropertiesSet();
        try {
            var template = new StringRedisTemplate(connection);
            var json = new ObjectMapper();
            var counters = new CounterServiceImpl(template, json, mock(ApplicationEventPublisher.class),
                    mock(RankingService.class));
            var consumer = new CounterAggregationConsumer(json, template);
            assertTrue(counters.like("knowpost", "11", 17));
            assertFalse(counters.like("knowpost", "11", 17));
            assertEquals(1L, template.opsForList().size(CounterEventProducer.PENDING));
            String payload = template.opsForList().index(CounterEventProducer.PENDING, 0);
            consumer.handle(payload);
            consumer.handle(payload);
            consumer.flush();
            consumer.flush();
            assertEquals(1L, counters.getCounts("knowpost", "11", List.of("like")).get("like"));
        } finally {
            connection.destroy();
        }
    }
}

@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="outing.temporaryRedis",matches="true")
class LocalCounterIT {
    @Test void duplicateRequestsRedeliveryAndRepeatedFlushProduceOneLike() throws Exception {
        var config=new org.springframework.data.redis.connection.RedisStandaloneConfiguration("127.0.0.1",23689);
        config.setDatabase(15);
        CounterJournalIntegrationTest.checkJournal(new LettuceConnectionFactory(config));
    }
}
