package com.tongji.outing;

import com.tongji.common.exception.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import java.util.*;

@Component
@RequiredArgsConstructor
@Slf4j
public class AdmissionGate {
    private final OutingService service;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    @Value("${outing.gate.enabled:true}") private boolean enabled;

    static final DefaultRedisScript<Long> RATE=new DefaultRedisScript<>("""
        local n=redis.call('INCR',KEYS[1])
        if n==1 then redis.call('PEXPIRE',KEYS[1],1000) end
        return n
        """,Long.class);
    static final DefaultRedisScript<Long> TAKE=new DefaultRedisScript<>("""
        local k=KEYS[1]
        if redis.call('EXISTS',k)==0 then
          if ARGV[3]=='' then return -1 end
          redis.call('HSET',k,'left',ARGV[3])
          redis.call('PEXPIRE',k,5000)
        end
        if redis.call('HEXISTS',k,ARGV[1])==1 then return 2 end
        if tonumber(redis.call('HGET',k,'left'))<=0 then return 0 end
        redis.call('HINCRBY',k,'left',-1)
        redis.call('HSET',k,ARGV[1],ARGV[2])
        return 1
        """,Long.class);
    static final DefaultRedisScript<Long> REFUND=new DefaultRedisScript<>("""
        if redis.call('HGET',KEYS[1],ARGV[1])~=ARGV[2] then return 0 end
        redis.call('HDEL',KEYS[1],ARGV[1])
        return redis.call('HINCRBY',KEYS[1],'left',1)
        """,Long.class);
    private static String bucket(String id){return "tx:seats:"+id;}
    private static BusinessException reject(String s){return new BusinessException(ErrorCode.BAD_REQUEST,s);}

    public String reserve(String id,long user) {
        if(!enabled) return service.reserve(id,user);
        String uid=Long.toString(user), token=UUID.randomUUID().toString();
        List<String> keys=List.of(bucket(id));
        long result;
        try {
            if(redis.execute(RATE,List.of("tx:rate:"+uid))>5) throw reject("操作频繁，请稍后再试");
            result=redis.execute(TAKE,keys,uid,token,"");
            if(result==-1) {
                var seats=db.query("SELECT available FROM outing WHERE id=?",(r,n)->r.getInt(1),id);
                if(seats.isEmpty()) throw reject("活动不存在");
                result=redis.execute(TAKE,keys,uid,token,seats.getFirst().toString());
            }
        } catch(org.springframework.dao.DataAccessException ex) {
            log.warn("报名准入暂不可用",ex);
            throw reject("报名服务繁忙，请稍后重试");
        }
        if(result!=1) {
            // Never return an uncommitted Redis token as a valid ticket.
            var existing=db.query("""
                SELECT ticket FROM outing_signup WHERE outing_id=? AND user_id=?
                AND state IN ('QUEUED','HELD','CONFIRMED')
                """,(r,n)->r.getString(1),id,user);
            if(!existing.isEmpty()) return existing.getFirst();
            throw reject(result==2?"报名处理中，请稍后刷新":"暂无可用名额，请稍后刷新");
        }
        String saved=null;
        try {
            saved=service.reserve(id,user,token);
            return saved;
        } finally {
            if(!token.equals(saved)) {
                try { redis.execute(REFUND,keys,uid,token); }
                catch(RuntimeException e){log.warn("预扣返还失败，等待快照过期 {}",id,e);}
            }
        }
    }
    @TransactionalEventListener
    public void invalidate(OutingService.Released e) {
        if(enabled) try {redis.delete(bucket(e.id()));}
        catch(RuntimeException failure){log.warn("名额快照失效失败 {}",e.id(),failure);}
    }
}
