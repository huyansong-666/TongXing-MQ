package com.tongji.counter.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.schema.CounterKeys;
import com.tongji.counter.schema.CounterSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import org.springframework.data.redis.core.ScanOptions;

/**
 * 计数事件聚合与刷写消费者。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>消费点赞/收藏等增量事件，<b>先按 eventId 去重</b>，再把增量写进 Redis 聚合桶（Hash）；</li>
 *   <li>以固定延迟定时任务把聚合增量折叠到 SDS 固定结构计数；</li>
 *   <li>刷写成功后扣减聚合字段，避免重复加算。</li>
 * </ul>
 *
 * <p><b>幂等设计（接入 MiniMQ 后最关键的一处改动）：</b>
 * MiniMQ 是"至少一次"语义。改造前的实现直接 HINCRBY，
 * 一旦发生重投（ACK 丢失、broker 重试、%DLQ% 重投）就会重复加。
 * 现在把「SETNX 去重键 + HINCRBY 聚合桶」放进同一个 Lua 脚本里原子执行：</p>
 * <pre>
 *   SETNX dedup:counter:{eventId} 1  -> 0 表示已处理过，直接返回（不重复加）
 *                                   -> 1 表示首次，PEXPIRE 7 天 + HINCRBY
 * </pre>
 * <p>之所以要原子：如果先 SETNX 成功、HINCRBY 失败，事件就被"标记成已处理但没生效"，
 * 重投也救不回来；放进同一个脚本后，脚本抛错等于两者都没执行，NACK 重投仍然是安全的。</p>
 */
@Slf4j
@Service
public class CounterAggregationConsumer {

    /** 去重键前缀，TTL 7 天（远大于 broker 的最长重试窗口）。 */
    private static final String DEDUP_PREFIX = "dedup:counter:";
    private static final long DEDUP_TTL_MS = 7L * 24 * 3600 * 1000;

    private final ObjectMapper objectMapper;
    private final StringRedisTemplate redis;
    private final DefaultRedisScript<Long> dedupIncrScript;
    private final DefaultRedisScript<Long> incrScript;

    // 使用 Redis Hash 作为持久化聚合桶：agg:{schema}:{etype}:{eid} ，field=idx ，value=delta
    public CounterAggregationConsumer(ObjectMapper objectMapper, StringRedisTemplate redis) {
        this.objectMapper = objectMapper;
        this.redis = redis;

        this.dedupIncrScript = new DefaultRedisScript<>();
        this.dedupIncrScript.setResultType(Long.class);
        this.dedupIncrScript.setScriptText(DEDUP_INCR_LUA);

        this.incrScript = new DefaultRedisScript<>();
        this.incrScript.setResultType(Long.class);
        this.incrScript.setScriptText(INCR_FIELD_LUA); // 原子将增量折叠到 SDS 指定段（大端 32 位）

    }

    /**
     * 处理一条计数事件（由 {@code MiniMQEventBootstrap} 注册的消费回调调用）。
     *
     * <p>正常返回 → SDK 自动 ACK；抛异常 → SDK 自动 NACK，broker 指数退避重投，
     * 超过 maxRetryTimes 后进入 {@code %DLQ%counter-events}。</p>
     *
     * @param message 事件 JSON
     */
    public void handle(String message) throws Exception {
        CounterEvent evt = objectMapper.readValue(message, CounterEvent.class);
        if (evt.getEventId() == null || evt.getEventId().isBlank()) {
            // 兼容没有 eventId 的历史消息：退化成"不去重"，至少不丢计数
            log.warn("计数事件缺少 eventId，跳过去重直接累加: etype={}, eid={}, metric={}",
                    evt.getEntityType(), evt.getEntityId(), evt.getMetric());
            redis.opsForHash().increment(CounterKeys.aggKey(evt.getEntityType(), evt.getEntityId()),
                    String.valueOf(evt.getIdx()), evt.getDelta());
            return;
        }

        String aggKey = CounterKeys.aggKey(evt.getEntityType(), evt.getEntityId());
        Long applied = redis.execute(dedupIncrScript,
                List.of(DEDUP_PREFIX + evt.getEventId(), aggKey),
                String.valueOf(evt.getIdx()),
                String.valueOf(evt.getDelta()),
                String.valueOf(DEDUP_TTL_MS));

        if (applied != null && applied == 0L) {
            // 重复投递：去重键已存在，说明上一次已经累加过
            log.info("重复计数事件已跳过: eventId={}, etype={}, eid={}, metric={}",
                    evt.getEventId(), evt.getEntityType(), evt.getEntityId(), evt.getMetric());
        }
    }

    /**
     * 将聚合增量刷写到 SDS 固定结构计数。
     * 固定延迟 1s，保证秒级最终一致性。
     */
    @Scheduled(fixedDelay = 1000L)
    public void flush() {
        var scan = ScanOptions.scanOptions()
                .match("agg:" + CounterSchema.SCHEMA_ID + ":*").count(100).build();
        try (var keys = redis.scan(scan)) {
            while (keys.hasNext()) {
                String aggKey = keys.next();
                String[] parts = aggKey.split(":", 4);
                if (parts.length != 4) continue;
                String cntKey = CounterKeys.sdsKey(parts[2], parts[3]);
                redis.execute(incrScript, List.of(cntKey, aggKey),
                        Integer.toString(CounterSchema.SCHEMA_LEN), Integer.toString(CounterSchema.FIELD_SIZE));
            }
        }
    }

    private static final String DEDUP_INCR_LUA = """
            local dedupKey = KEYS[1]
            local aggKey = KEYS[2]
            local field = ARGV[1]
            local delta = tonumber(ARGV[2])
            local ttlMs = tonumber(ARGV[3])

            if redis.call('SETNX', dedupKey, '1') == 0 then
              return 0
            end
            redis.call('PEXPIRE', dedupKey, ttlMs)
            redis.call('HINCRBY', aggKey, field, delta)
            return 1
            """;

    private static final String INCR_FIELD_LUA = """
            
            local length = tonumber(ARGV[1])
            local width = tonumber(ARGV[2])
            local fields = redis.call('HGETALL', KEYS[2])
            if #fields == 0 then return 0 end
            redis.call('SETNX', KEYS[1], string.rep(string.char(0), length * width))
            for i = 1, #fields, 2 do
              local idx = tonumber(fields[i])
              local delta = tonumber(fields[i+1])
              if idx and idx >= 0 and idx < length and delta then
                redis.call('BITFIELD', KEYS[1], 'OVERFLOW', 'SAT', 'INCRBY', 'u32', idx*width*8, delta)
                redis.call('HDEL', KEYS[2], fields[i])
              end
            end
            return 1
            """;
}
