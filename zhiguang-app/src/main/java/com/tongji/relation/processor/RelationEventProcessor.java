package com.tongji.relation.processor;

import com.tongji.relation.service.impl.RelationServiceImpl;
import com.tongji.relation.event.RelationEvent;
import com.tongji.relation.mapper.RelationMapper;
import com.tongji.counter.schema.UserCounterKeys;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Rebuild relationship projections from the current source row, including on redelivery. */
@Service
@RequiredArgsConstructor
public class RelationEventProcessor {
    private final RelationMapper mapper;
    private final StringRedisTemplate redis;
    private final RelationServiceImpl relations;
    private static final DefaultRedisScript<Long> REFRESH = new DefaultRedisScript<>("""
            for i = 1, 2 do
              redis.call('SETNX', KEYS[i], string.rep(string.char(0), 20))
              redis.call('BITFIELD', KEYS[i], 'SET', 'u32', (i-1)*32, ARGV[i])
            end
            redis.call('DEL', KEYS[3], KEYS[4])
            return 1
            """, Long.class);

    @Transactional
    public void process(RelationEvent event) {
        long from = event.fromUserId();
        long to = event.toUserId();
        mapper.lockUsers(from, to);
        mapper.refreshFollower(from, to);
        redis.execute(REFRESH, List.of(UserCounterKeys.sdsKey(from), UserCounterKeys.sdsKey(to),
                        "uf:flws:" + from, "uf:fans:" + to),
                String.valueOf(mapper.countFollowingActive(from)), String.valueOf(mapper.countFollowerActive(to)));
        relations.invalidateTop(from, to);
    }
}
