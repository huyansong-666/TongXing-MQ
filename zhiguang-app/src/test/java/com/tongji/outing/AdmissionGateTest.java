package com.tongji.outing;

import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import com.tongji.common.exception.BusinessException;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionGateTest {
    OutingService service=mock(OutingService.class);
    StringRedisTemplate redis=mock(StringRedisTemplate.class);
    AdmissionGate gate=new AdmissionGate(service,null,redis);
    List<String> seats=List.of("tx:seats:x");
    @BeforeEach void enable(){ReflectionTestUtils.setField(gate,"enabled",true);}
    @Test void rateLimitPreventsDatabaseWrite(){
        when(redis.execute(AdmissionGate.RATE,List.of("tx:rate:2"))).thenReturn(6L);
        assertThrows(BusinessException.class,()->gate.reserve("x",2));
        verifyNoInteractions(service);
    }
    @Test void rollbackReturnsOnlyTheCurrentToken(){
        when(redis.execute(AdmissionGate.RATE,List.of("tx:rate:2"))).thenReturn(1L);
        when(redis.execute(eq(AdmissionGate.TAKE),eq(seats),eq("2"),anyString(),eq(""))).thenReturn(1L);
        var token=org.mockito.ArgumentCaptor.forClass(String.class);
        when(service.reserve(eq("x"),eq(2L),anyString())).thenThrow(new IllegalStateException("rollback"));
        assertThrows(IllegalStateException.class,()->gate.reserve("x",2));
        verify(service).reserve(eq("x"),eq(2L),token.capture());
        verify(redis).execute(AdmissionGate.REFUND,seats,"2",token.getValue());
    }
}
