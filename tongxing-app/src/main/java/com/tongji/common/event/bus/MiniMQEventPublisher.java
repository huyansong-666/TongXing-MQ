package com.tongji.common.event.bus;

import com.minimq.client.MiniMQClientConfig;
import com.minimq.client.MiniMQProducer;
import com.minimq.common.protocol.ProduceResponse;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.LongAdder;

/**
 * 基于自研 MiniMQ 的事件发布实现。
 *
 * <p>生产端是同步 HTTP 调用（{@link MiniMQProducer#send(String, String, String)}）：
 * 相比常见 MQ 客户端的批量缓冲，这里多一次 RTT，但换来"发送即落盘、失败立刻可见"，
 * 对社区这种写 QPS 不高的场景更划算，也让面试时能说清楚每一条消息的去向。</p>
 *
 * <p>异常一律吞掉并计数：事件是业务事务提交后的旁路动作，
 * 不能因为 MQ 抖动把用户已经成功的关注/发布/点赞打回失败。</p>
 */
@Slf4j
@Component
public class MiniMQEventPublisher implements EventPublisher {

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private BookingTransport transport;
    private final com.minimq.client.PartitionRouter routes;
    private final java.util.List<MiniMQProducer> producers;
    private final LongAdder sentCounter = new LongAdder();
    private final LongAdder failedCounter = new LongAdder();

    public MiniMQEventPublisher(MiniMQEventProperties properties) {
        routes=new com.minimq.client.PartitionRouter(properties.getBrokerUrl(),properties.getQueueCount());
        producers=routes.brokers().stream().map(url -> new MiniMQProducer(MiniMQClientConfig.of(url).retry(1,100))).toList();
        log.info("MiniMQ producer 初始化: broker={}", properties.getBrokerUrl());
    }

    @Override
    public void send(String topic, String key, String payload) {
        if (payload == null) {
            log.warn("丢弃空事件: topic={}, key={}", topic, key);
            return;
        }
        try {
            sendStrict(topic, key, payload);
        } catch (Exception e) {
            failedCounter.increment();
            // 不抛出：调用方大多在 @TransactionalEventListener(AFTER_COMMIT) 里，此时业务已经提交
            log.warn("事件投递失败（已跳过，由 Outbox 或消费端幂等兜底）: topic={}, key={}, err={}",
                    topic, key, e.getMessage());
        }
    }

    /**
     * 严格投递：异常向上抛出，供 Outbox Relay 判断是否需要重试。
     *
     * <p>注意计数口径：{@link #failedCounter} 只在 {@link #send} 的兜底分支累加，
     * 避免 Relay 重试时把同一次失败重复计数。</p>
     */
    @Override
    public void sendStrict(String topic, String key, String payload) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if(transport!=null && com.tongji.outing.OutingService.TOPIC.equals(topic)) {
            transport.append(payload);
            sentCounter.increment();
            return;
        }
        sendDelayedStrict(topic,key,payload,0);
    }

    void sendDelayed(String topic,String key,String payload,long delayMs) {
        try {sendDelayedStrict(topic,key,payload,delayMs);}
        catch(RuntimeException e){log.warn("延迟队列暂不可用，等待数据库到期扫描 {}",key,e);}
    }
    public void sendDelayedStrict(String topic,String key,String payload,long delayMs) {
        var route=routes.route(key);
        var msg=new com.minimq.common.model.Message(topic,key,payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        msg.queueId=route.queueId();
        msg.delayMs=delayMs;
        ProduceResponse response=producers.get(route.slot()).send(msg);
        sentCounter.increment();
        if (log.isDebugEnabled()) {
            log.debug("事件已投递: topic={}, key={}, queue={}, offset={}, msgId={}",
                    topic, key,
                    response == null ? -1 : response.queueId,
                    response == null ? -1 : response.offset,
                    response == null ? null : response.msgId);
        }
    }

    /** 已成功投递条数（/actuator 或排查时用）。 */
    public long sentCount() {
        return sentCounter.sum();
    }

    /** 投递失败条数。 */
    public long failedCount() {
        return failedCounter.sum();
    }

    @PreDestroy
    public void close() {
        log.info("MiniMQ producer 关闭: sent={}, failed={}", sentCount(), failedCount());
        producers.forEach(MiniMQProducer::close);
    }
}
