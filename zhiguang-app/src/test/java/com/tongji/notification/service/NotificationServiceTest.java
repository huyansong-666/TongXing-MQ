package com.tongji.notification.service;

import com.tongji.notification.event.NotificationEvent;
import com.tongji.notification.mapper.NotificationMapper;
import com.tongji.notification.model.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationMapper notificationMapper;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(notificationMapper);
    }

    @Test
    void handleShouldInsertOnceAndUseDedupKey() {
        when(notificationMapper.insertIgnore(any())).thenReturn(1);
        NotificationEvent event = new NotificationEvent("e1", "LIKE", 7L, 5L,
                "POST", 100L, "赞了你的知文", "LIKE:e1");

        boolean inserted = notificationService.handle(event);

        assertThat(inserted).isTrue();
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationMapper).insertIgnore(captor.capture());
        Notification saved = captor.getValue();
        assertThat(saved.getRecipientId()).isEqualTo(7L);
        assertThat(saved.getActorId()).isEqualTo(5L);
        assertThat(saved.getType()).isEqualTo("LIKE");
        assertThat(saved.getDedupKey()).isEqualTo("LIKE:e1");
        assertThat(saved.getIsRead()).isFalse();
    }

    @Test
    void duplicateDeliveryShouldNotThrowAndShouldReturnFalse() {
        // 唯一键冲突被 INSERT IGNORE 吞掉，返回 0；不能抛异常，否则会触发无意义的 NACK 重试
        when(notificationMapper.insertIgnore(any())).thenReturn(0);
        NotificationEvent event = new NotificationEvent("e1", "COMMENT", 7L, 5L,
                "POST", 100L, "评论了你的知文", "COMMENT:9:7");

        assertThat(notificationService.handle(event)).isFalse();
    }

    @Test
    void selfActionShouldNotCreateNotification() {
        NotificationEvent event = new NotificationEvent("e1", "LIKE", 7L, 7L,
                "POST", 100L, "赞了你的知文", "LIKE:e1");

        assertThat(notificationService.handle(event)).isFalse();
        verifyNoInteractions(notificationMapper);
    }

    @Test
    void invalidEventShouldBeDropped() {
        assertThat(notificationService.handle(null)).isFalse();
        verify(notificationMapper, never()).insertIgnore(any());
    }

    @Test
    void markReadShouldIgnoreInvalidIds() {
        assertThat(notificationService.markRead(7L, java.util.List.of(-1L, 0L))).isZero();
        verify(notificationMapper, never()).markRead(anyLong(), any());
    }
}
