package com.tongji.outing;

import com.tongji.outbox.OutboxService;
import com.tongji.common.exception.BusinessException;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class OutingServiceTest {
    JdbcTemplate db;
    OutingService a,b;
    String id;
    DriverManagerDataSource source(String url) {
        return new DriverManagerDataSource(url,url.startsWith("jdbc:mysql")?"root":"sa","");
    }
    OutingService instance(String url) {
        var ds=source(url);
        var sql=new JdbcTemplate(ds);
        return new OutingService(sql,new TransactionTemplate(new DataSourceTransactionManager(ds)),new OutboxService(null,null) {
            @Override public void append(String topic,String key,Object value) {
                sql.update("INSERT INTO events VALUES(?)",((OutingService.Reservation)value).ticket());
            }
        });
    }
    @BeforeEach void setup() throws Exception {
        String url="jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000";
        if(Boolean.getBoolean("outing.temporaryMysql")){
            url="jdbc:mysql://127.0.0.1:23487/tx_"+UUID.randomUUID().toString().replace("-","")+
                "?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true";
        }
        a=instance(url); b=instance(url);
        db=new JdbcTemplate(source(url));
        for(String sql:Files.readString(Path.of("../db/outing.sql")).split(";")) if(!sql.isBlank()) db.execute(sql);
        db.execute("CREATE TABLE events(ticket VARCHAR(36) PRIMARY KEY)");
        id=a.create(500,new OutingService.Draft("崂山徒步","北九水","自带饮水",0,System.currentTimeMillis()+3600000,8));
    }
    int left(){return a.list(1).getFirst().available();}
    @Test void burst() throws Exception {
        var gate=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(24)){
            var tasks=new ArrayList<Future<String>>();
            for(int i=0;i<96;i++){
                int n=i;
                tasks.add(pool.submit(()->{
                    gate.await();
                    try{return (n%2==0?a:b).reserve(id,n%31);}
                    catch(BusinessException e){assertEquals("名额已满",e.getMessage());return "";}
                }));
            }
            gate.countDown();
            var tickets=new HashSet<String>();
            for(var t:tasks) tickets.add(t.get(30,TimeUnit.SECONDS));
            tickets.remove("");
            assertEquals(8,tickets.size());
        }
        assertEquals(0,left());
        assertEquals(8,db.queryForObject("SELECT COUNT(*) FROM events",Integer.class));
    }
    @Test void staleTicketsAndReplay(){
        String t=a.reserve(id,1);
        assertEquals(t,b.reserve(id,1));
        assertThrows(BusinessException.class,()->a.confirm(id,1,t));
        var event=new OutingService.Reservation(id,t);
        b.receive(event); a.receive(event);
        assertThrows(BusinessException.class,()->a.confirm(id,2,t));
        a.confirm(id,1,t);b.confirm(id,1,t);
        assertFalse(b.release(id,2,t,false));
        assertTrue(b.release(id,1,t,false));
        assertFalse(a.release(id,1,t,false));
        String fresh=a.reserve(id,1);
        b.receive(event);
        assertNotEquals(t,fresh);
        assertEquals("QUEUED",a.list(1).getFirst().state());
        assertFalse(a.release(id,1,t,false));
        db.update("UPDATE outing_signup SET deadline=0");
        b.expire(); a.expire();
        assertEquals(8,left());
        assertEquals("EXPIRED",a.list(1).getFirst().state());
    }
    @Test void expiredTicketCannotConfirmAndConcurrentReleasesOnlyRefundOnce() throws Exception {
        String ticket=a.reserve(id,1);
        a.receive(new OutingService.Reservation(id,ticket));
        db.update("UPDATE outing_signup SET deadline=0");
        assertThrows(BusinessException.class,()->b.confirm(id,1,ticket));
        try(var pool=Executors.newFixedThreadPool(8)){
            var jobs=new ArrayList<Future<Boolean>>();
            for(int i=0;i<16;i++){
                var svc=i%2==0?a:b;
                jobs.add(pool.submit(()->svc.release(id,1,ticket,true)));
            }
            int refunds=0;
            for(var job:jobs) if(job.get()) refunds++;
            assertEquals(1,refunds);
        }
        assertEquals(8,left());
    }
    @Test void rollsBackOnOutboxFailure(){
        db.execute("DROP TABLE events");
        assertThrows(org.springframework.dao.DataAccessException.class,()->a.reserve(id,4));
        assertEquals(8,left());assertNull(a.list(4).getFirst().ticket());
    }
}
