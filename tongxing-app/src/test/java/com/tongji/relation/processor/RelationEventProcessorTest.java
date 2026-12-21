package com.tongji.relation.processor;

import com.tongji.relation.event.RelationEvent;
import com.tongji.relation.mapper.RelationMapper;
import com.tongji.relation.service.impl.RelationServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class RelationEventProcessorTest {
    @Test
    void oldCancelMessagesCanRetryAndReconcileTheLatestRelationship() {
        var mapper = mock(RelationMapper.class);
        var processor = new RelationEventProcessor(mapper, mock(StringRedisTemplate.class),
                mock(RelationServiceImpl.class));
        var oldCancel = new RelationEvent("FollowCanceled", 1L, 2L, null);
        when(mapper.refreshFollower(1, 2)).thenThrow(new IllegalStateException("DB busy")).thenReturn(1);
        assertThrows(IllegalStateException.class, () -> processor.process(oldCancel));
        processor.process(oldCancel);
        processor.process(new RelationEvent("FollowCreated", 1L, 2L, 42L));
        processor.process(oldCancel);
        verify(mapper, times(4)).refreshFollower(1, 2);
        verify(mapper, times(3)).countFollowerActive(2L);
    }
}
