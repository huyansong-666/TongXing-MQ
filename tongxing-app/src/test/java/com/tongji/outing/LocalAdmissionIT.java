package com.tongji.outing;

import com.tongji.common.exception.BusinessException;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="outing.temporaryRedis",matches="true")
class LocalAdmissionIT {
    LettuceConnectionFactory connection;
    StringRedisTemplate redis;
    final OutingServiceTest fixture=new OutingServiceTest();
    AdmissionGate first,second;
    AdmissionGate gate(OutingService service){
        var gate=new AdmissionGate(service,fixture.db,redis);
        ReflectionTestUtils.setField(gate,"enabled",true);
        return gate;
    }
    @BeforeEach void start() throws Exception{
        var config=new RedisStandaloneConfiguration("127.0.0.1",23689);
        config.setDatabase(14);
        connection=new LettuceConnectionFactory(config);
        connection.afterPropertiesSet();
        redis=new StringRedisTemplate(connection);
        fixture.setup();
        first=gate(fixture.a);second=gate(fixture.b);
    }
    @AfterEach void close(){connection.destroy();}
    @Test void sharedRateAndRetry() throws Exception{
        String ticket=first.reserve(fixture.id,101);
        for(int i=1;i<5;i++) assertEquals(ticket,(i%2==0?first:second).reserve(fixture.id,101));
        assertEquals("操作频繁，请稍后再试",assertThrows(BusinessException.class,()->second.reserve(fixture.id,101)).getMessage());
        Thread.sleep(1100);
        assertEquals(ticket,second.reserve(fixture.id,101));
        assertEquals(7,fixture.left());
        assertEquals("7",redis.opsForHash().get("tx:seats:"+fixture.id,"left"));
    }
    @Test void burstAcrossTwoGates() throws Exception{
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(16)){
            var requests=new ArrayList<Future<String>>();
            for(int i=0;i<64;i++){
                int user=i;
                requests.add(pool.submit(()->{
                    start.await();
                    try{return (user%2==0?first:second).reserve(fixture.id,user);}
                    catch(BusinessException e){assertEquals("暂无可用名额，请稍后刷新",e.getMessage());return "";}
                }));
            }
            start.countDown();
            var tickets=new HashSet<String>();
            for(var request:requests)tickets.add(request.get(20,TimeUnit.SECONDS));
            tickets.remove("");
            assertEquals(8,tickets.size());
            assertEquals(0,fixture.left());
            assertEquals(8,fixture.db.queryForObject("SELECT COUNT(*) FROM events",Integer.class));
            assertEquals("0",redis.opsForHash().get("tx:seats:"+fixture.id,"left"));
        }
    }
    @Test void wrongOwnerAndRollback(){
        var keys=List.of("tx:seats:"+fixture.id);
        assertEquals(1L,redis.execute(AdmissionGate.TAKE,keys,"200","current","8"));
        assertEquals(0L,redis.execute(AdmissionGate.REFUND,keys,"200","old"));
        assertEquals("7",redis.opsForHash().get(keys.getFirst(),"left"));
        assertEquals(8L,redis.execute(AdmissionGate.REFUND,keys,"200","current"));
        fixture.db.execute("DROP TABLE events");
        assertThrows(org.springframework.dao.DataAccessException.class,()->second.reserve(fixture.id,200));
        assertEquals("8",redis.opsForHash().get(keys.getFirst(),"left"));
        assertEquals(8,fixture.left());
    }
}
