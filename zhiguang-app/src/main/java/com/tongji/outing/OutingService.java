package com.tongji.outing;

import com.tongji.common.exception.BusinessException;
import com.tongji.common.exception.ErrorCode;
import com.tongji.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;

@Service
@RequiredArgsConstructor
public class OutingService {
    public static final String TOPIC = "outing-reserved";
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final OutboxService outbox;
    public record Draft(String title,String place,String details,long opensAt,long startsAt,int capacity) {}
    public record Card(String id,String title,String place,String details,long opensAt,long startsAt,
                       int capacity,int available,boolean host,String state,String ticket,long deadline) {}
    public record Reservation(String outingId,String ticket,long deadline) {
        public Reservation(String outingId,String ticket){ this(outingId,ticket,0L); }
    }
    public static final String EXPIRY="outing-expiry";
    private static BusinessException fail(String message) {
        return new BusinessException(ErrorCode.BAD_REQUEST,message);
    }
    private static String clean(String s,int max) {
        if (s==null || s.isBlank() || s.length()>max) throw fail("请检查活动信息及字数限制");
        return s.strip();
    }
    public String create(long user,Draft d) {
        if (d.capacity()<1 || d.capacity()>10000 || d.startsAt()<=Math.max(d.opensAt(),System.currentTimeMillis()))
            throw fail("人数须在 1 到 10000 之间，出发时间须晚于当前时间和开放时间");
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO outing(id,host_id,title,place,details,opens_at,starts_at,capacity,available) VALUES(?,?,?,?,?,?,?,?,?)",
            id,user,clean(d.title(),80),clean(d.place(),160),clean(d.details(),1200),d.opensAt(),d.startsAt(),d.capacity(),d.capacity());
        return id;
    }
    public List<Card> list(long user) {
        return list(user,false);
    }
    public List<Card> list(long user,boolean mine) {
        return db.query("""
            SELECT o.*,s.state,s.ticket,s.deadline FROM outing o LEFT JOIN outing_signup s
            ON s.outing_id=o.id AND s.user_id=? WHERE o.starts_at>?
            AND (?=0 OR o.host_id=? OR s.state IN ('QUEUED','HELD','CONFIRMED'))
            ORDER BY o.starts_at,o.id LIMIT 100
            """,(rs,n)->new Card(rs.getString("id"),rs.getString("title"),rs.getString("place"),
            rs.getString("details"),rs.getLong("opens_at"),rs.getLong("starts_at"),rs.getInt("capacity"),
            rs.getInt("available"),rs.getLong("host_id")==user,rs.getString("state"),rs.getString("ticket"),
            rs.getLong("deadline")),user,System.currentTimeMillis(),mine?1:0,user);
    }
    // All transitions that change inventory lock the outing before the signup.
    public String reserve(String id,long user) {
        return reserve(id,user,UUID.randomUUID().toString());
    }
    String reserve(String id,long user,String ticket) {
        return tx.execute(status -> {
            var times=db.query("SELECT opens_at,starts_at,host_id FROM outing WHERE id=? FOR UPDATE",
                (r,n)->new long[]{r.getLong(1),r.getLong(2),r.getLong(3)},id);
            if(times.isEmpty()) throw fail("活动不存在");
            long[] t=times.getFirst();
            long now=System.currentTimeMillis();
            if(t[2]==user) throw fail("发起人无需报名");
            if(now<t[0] || now>=t[1]) throw fail("当前不在报名时间内");
            var old=db.query("SELECT ticket,state FROM outing_signup WHERE outing_id=? AND user_id=? FOR UPDATE",
                (r,n)->new String[]{r.getString(1),r.getString(2)},id,user);
            if(!old.isEmpty() && !Set.of("EXPIRED","CANCELLED").contains(old.getFirst()[1]))
                return old.getFirst()[0];
            if(db.update("UPDATE outing SET available=available-1 WHERE id=? AND available>0",id)!=1)
                throw fail("名额已满");

            long deadline=Math.min(t[1],now+900_000);
            if(old.isEmpty())
                db.update("INSERT INTO outing_signup(outing_id,user_id,ticket,state,deadline) VALUES(?,?,?,'QUEUED',?)",id,user,ticket,deadline);
            else db.update("UPDATE outing_signup SET ticket=?,state='QUEUED',deadline=? WHERE outing_id=? AND user_id=?",ticket,deadline,id,user);
            // Keep different applicants independent even for the same hot event.
            outbox.append(TOPIC,ticket,new Reservation(id,ticket,deadline));
            return ticket;
        });
    }
    public void receive(Reservation r) {
        db.update("UPDATE outing_signup SET state='HELD' WHERE outing_id=? AND ticket=? AND state='QUEUED' AND deadline>?",
            r.outingId(),r.ticket(),System.currentTimeMillis());
    }
    public void confirm(String id,long user,String ticket) {
        tx.executeWithoutResult(status -> {
            var s=db.query("SELECT state,deadline FROM outing_signup WHERE outing_id=? AND user_id=? AND ticket=? FOR UPDATE",
                (r,n)->Map.entry(r.getString(1),r.getLong(2)),id,user,ticket);
            if(s.isEmpty()) throw fail("报名凭证无效");
            var row=s.getFirst();
            if(row.getKey().equals("CONFIRMED")) return;
            if(!row.getKey().equals("HELD") || row.getValue()<=System.currentTimeMillis()) throw fail("名额尚未就绪或已过期");
            db.update("UPDATE outing_signup SET state='CONFIRMED' WHERE ticket=?",ticket);
        });
    }
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher events;
    public record Released(String id) {}
    public boolean release(String id,long user,String ticket,boolean timeout) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            var start=db.query("SELECT starts_at FROM outing WHERE id=? FOR UPDATE",(r,n)->r.getLong(1),id);
            long now=System.currentTimeMillis();
            if(start.isEmpty() || (!timeout && start.getFirst()<=now)) return false;
            String condition=timeout?"state IN ('HELD','QUEUED') AND deadline<=?":"state IN ('HELD','QUEUED','CONFIRMED') AND user_id=?";
            int changed=db.update("UPDATE outing_signup SET state=? WHERE outing_id=? AND ticket=? AND "+condition,
                timeout?"EXPIRED":"CANCELLED",id,ticket,timeout?now:user);
            if(changed==1) db.update("UPDATE outing SET available=available+1 WHERE id=?",id);
            if(changed==1 && events!=null) events.publishEvent(new Released(id));
            return changed==1;
        }));
    }
    @Scheduled(fixedDelay=5000)
    public void expire() {
        var due=db.query("""
            SELECT outing_id,ticket FROM outing_signup WHERE state IN ('QUEUED','HELD')
            AND deadline<=? ORDER BY deadline LIMIT 200
            """,(r,n)->new Reservation(r.getString(1),r.getString(2)),System.currentTimeMillis());
        for(var r:due) release(r.outingId(),0,r.ticket(),true);
    }
}
