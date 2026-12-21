package com.tongji.knowpost.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FeedGenerationTest {
    String epoch(KnowPostFeedServiceImpl app){
        return (String)ReflectionTestUtils.getField(app,"generation");
    }
    @Test void delayedReaderKeepsItsOldNamespace() {
        var redis=mock(StringRedisTemplate.class);
        ValueOperations<String,String> values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var shared=new AtomicReference<>("v0:");
        when(values.get("feed:generation")).thenAnswer(i->shared.get());
        doAnswer(i->{shared.set(i.getArgument(1));return null;})
            .when(values).set(eq("feed:generation"),anyString());
        var a=new KnowPostFeedServiceImpl(null,redis,null,null,null,null,null);
        var b=new KnowPostFeedServiceImpl(null,redis,null,null,null,null,null);
        a.syncGeneration(); b.syncGeneration();
        String inFlight=epoch(b);
        a.onPostChange(new KnowPostServiceImpl.FeedChanged(10));
        assertEquals(inFlight,epoch(b));
        assertNotEquals(inFlight,epoch(a));
        b.syncGeneration();
        assertEquals(epoch(a),epoch(b));
        assertNotEquals(inFlight,epoch(b));
    }
}
