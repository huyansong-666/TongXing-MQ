package com.tongji.outbox;

import com.tongji.common.event.bus.EventPublisher;
import com.tongji.outbox.mapper.OutboxMapper;
import com.tongji.outbox.model.OutboxMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock
    private OutboxMapper outboxMapper;
    @Mock
    private EventPublisher eventPublisher;

    private OutboxProperties properties;
    private OutboxRelay relay;

    @BeforeEach
    void setUp() {
        properties = new OutboxProperties();
        properties.setBatchSize(10);
        properties.setMaxRetry(3);
        properties.setRetryBaseSeconds(2);
        properties.setRetryMaxSeconds(60);
        relay = new OutboxRelay(outboxMapper, eventPublisher, properties);
    }

    @Test
    void shouldMarkSentAfterSuccessfulDelivery() {
        when(outboxMapper.selectPending(10)).thenReturn(List.of(message(1L, "search-index-events", "100", "{}"),
                message(2L, "notification-events", "notify:7", "{}")));
        when(outboxMapper.claim(anyLong(), anyString())).thenReturn(1);

        when(outboxMapper.markSent(anyLong(), anyString())).thenReturn(1);
        int sent = relay.relayOnce();

        assertThat(sent).isEqualTo(2);
        verify(eventPublisher).sendStrict("search-index-events", "100", "{}");
        verify(eventPublisher).sendStrict("notification-events", "notify:7", "{}");
        verify(outboxMapper, times(2)).markSent(anyLong(), anyString());
        verify(outboxMapper, never()).markRetry(anyLong(), anyString(), any(), anyString(), anyInt());
    }

    @Test
    void shouldScheduleRetryWithBackoffWhenDeliveryFails() {
        when(outboxMapper.selectPending(10)).thenReturn(List.of(message(1L, "search-index-events", "100", "{}")));
        when(outboxMapper.claim(eq(1L), anyString())).thenReturn(1);
        doThrow(new RuntimeException("broker down")).when(eventPublisher)
                .sendStrict(anyString(), anyString(), anyString());

        relay.relayOnce();

        ArgumentCaptor<LocalDateTime> nextRetry = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(outboxMapper).markRetry(eq(1L), anyString(), nextRetry.capture(), contains("broker down"), eq(3));
        verify(outboxMapper, never()).markSent(anyLong(), anyString());
        // 第一次失败退避 2^0 * 2 = 2 秒
        assertThat(nextRetry.getValue()).isAfter(LocalDateTime.now().plusSeconds(1));
    }

    @Test
    void shouldStopBatchAfterThreeConsecutiveFailures() {
        when(outboxMapper.selectPending(10)).thenReturn(List.of(
                message(1L, "t", "a", "{}"),
                message(2L, "t", "b", "{}"),
                message(3L, "t", "c", "{}"),
                message(4L, "t", "d", "{}"),
                message(5L, "t", "e", "{}")));
        when(outboxMapper.claim(anyLong(), anyString())).thenReturn(1);
        doThrow(new RuntimeException("down")).when(eventPublisher)
                .sendStrict(anyString(), anyString(), anyString());

        int sent = relay.relayOnce();

        assertThat(sent).isZero();
        // 连续 3 条失败后结束本批，避免 broker 挂掉时每条都等一次超时
        verify(eventPublisher, times(3)).sendStrict(anyString(), anyString(), anyString());
        verify(outboxMapper, times(3)).markRetry(anyLong(), anyString(), any(), anyString(), eq(3));
    }

    @Test
    void shouldSkipMessageAlreadyClaimedByAnotherWorker() {
        when(outboxMapper.selectPending(10)).thenReturn(List.of(message(1L, "t", "a", "{}")));
        when(outboxMapper.claim(eq(1L), anyString())).thenReturn(0);

        int sent = relay.relayOnce();

        assertThat(sent).isZero();
        verify(eventPublisher, never()).sendStrict(anyString(), anyString(), anyString());
    }

    @Test
    void periodicallyRecoversExpiredClaimsEvenIfStartupWasTooEarly() {
        relay.scheduledRelay();
        relay.scheduledRelay();
        verify(outboxMapper, times(2)).recoverStale(properties.getStaleSeconds());
    }

    private OutboxMessage message(long id, String topic, String key, String payload) {
        OutboxMessage message = new OutboxMessage();
        message.setId(id);
        message.setTopic(topic);
        message.setMsgKey(key);
        message.setPayload(payload);
        message.setRetryCount(0);
        return message;
    }
}
