package com.tongji.common.event.bus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.outing.OutingService;
import com.minimq.client.MiniMQAdminClient;
import com.minimq.client.MiniMQClientConfig;
import com.minimq.client.MessageListener;
import com.minimq.client.MiniMQConsumer;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.TopicInfo;
import com.tongji.counter.event.CounterAggregationConsumer;
import com.tongji.notification.event.NotificationEvent;
import com.tongji.notification.service.NotificationService;
import com.tongji.relation.event.RelationEvent;
import com.tongji.relation.processor.RelationEventProcessor;
import com.tongji.search.event.SearchIndexEvent;
import com.tongji.search.index.SearchIndexService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Starts independent, retryable consumer sets per broker slot. */
@Slf4j
@Component
public class MiniMQEventBootstrap implements SmartLifecycle {

    private final MiniMQEventProperties properties;
    private final ObjectMapper objectMapper;
    private final RelationEventProcessor relationEventProcessor;
    private final SearchIndexService searchIndexService;
    private final CounterAggregationConsumer counterAggregationConsumer;
    private final NotificationService notificationService;
    private final OutingService outings;
    private final MiniMQEventPublisher publisher;

    private final List<MiniMQClientConfig> configs;
    private final List<MiniMQAdminClient> admins;
    private final List<MiniMQConsumer> consumers = new ArrayList<>();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Thread bootstrapThread;

    public MiniMQEventBootstrap(MiniMQEventProperties properties,
                                ObjectMapper objectMapper,
                                RelationEventProcessor relationEventProcessor,
                                SearchIndexService searchIndexService,
                                CounterAggregationConsumer counterAggregationConsumer,
                                NotificationService notificationService, OutingService outings, MiniMQEventPublisher publisher) {
        this.publisher=publisher;
        this.outings=outings;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.relationEventProcessor = relationEventProcessor;
        this.searchIndexService = searchIndexService;
        this.counterAggregationConsumer = counterAggregationConsumer;
        this.notificationService = notificationService;
        configs=new com.minimq.client.PartitionRouter(properties.getBrokerUrl(),properties.getQueueCount())
                .brokers().stream().map(url -> {
                    var config=MiniMQClientConfig.of(url);
                    config.coordinated=true;
                    return config;
                }).toList();
        admins=configs.stream().map(MiniMQAdminClient::new).toList();
    }

    @Override
    public void start() {
        if (!properties.isEnabled()) {
            log.warn("MiniMQ 事件总线已关闭（minimq.enabled=false），事件不会进入队列");
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(this::bootstrapWithRetry, "minimq-event-bootstrap");
        t.setDaemon(true);
        this.bootstrapThread = t;
        t.start();
    }

    /**
     * 重试循环：broker 没起来就间隔重试，直到成功或应用关闭。
     * 注意这里刻意不设次数上限 —— 应用可能先于 broker 启动几分钟。
     */
    private void bootstrapWithRetry() {
        boolean[] ready=new boolean[admins.size()];
        int remaining=admins.size();
        while(running.get() && remaining>0) {
            for(int i=0;i<ready.length && running.get();i++) {
                if(ready[i]) continue;
                try {
                    ensureTopics(admins.get(i));
                    startConsumers(configs.get(i));
                    ready[i]=true;
                    remaining--;
                    log.info("MiniMQ slot {} ready",i);
                } catch(Exception ex) {
                    log.warn("MiniMQ slot {} not ready: {}",i,ex.getMessage());
                }
            }
            if(remaining>0) sleepQuietly(properties.getBootstrapRetryMs());
        }
    }

    private void ensureTopics(MiniMQAdminClient adminClient) {
        ensureTopic(adminClient, OutingService.EXPIRY, "报名到期");
        ensureTopic(adminClient, OutingService.TOPIC, "活动名额预留");
        ensureTopic(adminClient, properties.getRelationTopic(), "关注/取关事件");
        ensureTopic(adminClient, properties.getSearchIndexTopic(), "知文搜索索引事件");
        ensureTopic(adminClient, properties.getCounterTopic(), "点赞/收藏计数增量事件");
        ensureTopic(adminClient, properties.getNotificationTopic(), "关注/点赞/评论通知事件");
    }

    private void ensureTopic(MiniMQAdminClient adminClient, String topic, String description) {
        try {
            CreateTopicRequest request = new CreateTopicRequest();
            request.topic = topic;
            request.queueCount = properties.getQueueCount();
            request.description = description;
            TopicInfo info = adminClient.createTopic(request);
            log.info("创建 Topic: {} (queues={})", topic,
                    info == null || info.queues == null ? properties.getQueueCount() : info.queues.size());
        } catch (MiniMQException e) {
            if (e.getErrorCode() == ErrorCode.TOPIC_ALREADY_EXISTS) {
                if(adminClient.getTopic(topic).queueCount!=properties.getQueueCount())
                    throw new IllegalStateException("queue count changed for "+topic);
                log.info("Topic 已存在，跳过创建: {}", topic);
                return;
            }
            throw e;
        }
    }

    private synchronized void startConsumers(MiniMQClientConfig config) {
        if(!running.get()) return;
        List<MiniMQConsumer> started=new ArrayList<>();
        try {
            started.add(newConsumer(config, properties.getRelationGroup(), properties.getRelationTopic(), this::onRelationMessage));
            started.add(newConsumer(config, properties.getSearchIndexGroup(), properties.getSearchIndexTopic(), this::onSearchIndexMessage));
            started.add(newConsumer(config, properties.getCounterGroup(), properties.getCounterTopic(), this::onCounterMessage));
            started.add(newConsumer(config, properties.getNotificationGroup(), properties.getNotificationTopic(), this::onNotificationMessage));
            started.add(newConsumer(config, "outing-reservations",OutingService.TOPIC,
                msg -> {
                    var r=objectMapper.readValue(msg.bodyUtf8(),OutingService.Reservation.class);
                    outings.receive(r);
                    publisher.sendDelayedStrict(OutingService.EXPIRY,r.ticket(),msg.bodyUtf8(),
                            Math.max(0,r.deadline()-System.currentTimeMillis()));
                }));
            started.add(newConsumer(config,"outing-timeouts",OutingService.EXPIRY,msg -> {
                var r=objectMapper.readValue(msg.bodyUtf8(),OutingService.Reservation.class);
                outings.release(r.outingId(),0,r.ticket(),true);
            }));
            started.forEach(MiniMQConsumer::start);
        } catch (RuntimeException e) {
            // 起一半失败：把已经建好的客户端关掉，避免重试时连接/线程泄漏
            started.forEach(c -> {
                try {
                    c.close();
                } catch (Exception ignored) {
                    // 清理阶段的异常不需要覆盖原始失败原因
                }
            });
            throw e;
        }
        consumers.addAll(started);
    }

    private MiniMQConsumer newConsumer(MiniMQClientConfig clientConfig, String group, String topic, MessageListener listener) {
        return new MiniMQConsumer(clientConfig, group, topic, List.of(), properties.getPollSize(),
                properties.getLongPollMs(), listener);
    }

    // ------------------------------------------------------------------ 回调

    /**
     * 关系事件：关注 / 取关 → 粉丝表、关注 ZSet 缓存、用户维度计数。
     * 正常返回由 SDK 自动 ACK；抛异常自动 NACK（broker 按指数退避重投，超限进 %DLQ%）.
     */
    private void onRelationMessage(MessageVO message) throws Exception {
        String body = message.bodyUtf8();
        RelationEvent event = objectMapper.readValue(body, RelationEvent.class);
        relationEventProcessor.process(event);
        if (log.isDebugEnabled()) {
            log.debug("消费关系事件: queue={}, offset={}, type={}", message.queueId, message.offset, event.type());
        }
    }

    /**
     * 搜索索引事件：upsert / delete → ES。
     * 文档 ID 就是知文 ID，重复消费是覆盖写，天然幂等。
     */
    private void onSearchIndexMessage(MessageVO message) throws Exception {
        String body = message.bodyUtf8();
        SearchIndexEvent event = objectMapper.readValue(body, SearchIndexEvent.class);
        if ("delete".equalsIgnoreCase(event.op())) {
            searchIndexService.softDeleteKnowPost(event.id());
        } else {
            searchIndexService.upsertKnowPost(event.id());
        }
        if (log.isDebugEnabled()) {
            log.debug("消费索引事件: queue={}, offset={}, op={}, id={}", message.queueId, message.offset, event.op(), event.id());
        }
    }

    /**
     * 计数事件：交给聚合消费者（内部按 eventId 做 Redis 去重，再 HINCRBY 聚合桶）。
     */
    private void onCounterMessage(MessageVO message) throws Exception {
        counterAggregationConsumer.handle(message.bodyUtf8());
    }

    /**
     * 通知事件：关注 / 点赞 / 评论 → notifications 表。
     * 落库用 dedup_key 唯一键做幂等，重复投递不会产生第二条通知。
     */
    private void onNotificationMessage(MessageVO message) throws Exception {
        NotificationEvent event = objectMapper.readValue(message.bodyUtf8(), NotificationEvent.class);
        boolean inserted = notificationService.handle(event);
        if (log.isDebugEnabled()) {
            log.debug("消费通知事件: queue={}, offset={}, type={}, recipient={}, inserted={}",
                    message.queueId, message.offset, event.type(), event.recipientId(), inserted);
        }
    }

    // -------------------------------------------------------------- lifecycle

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (bootstrapThread != null) {
            bootstrapThread.interrupt();
        }
        for (MiniMQConsumer consumer : consumers) {
            try {
                consumer.close();
            } catch (Exception e) {
                log.warn("关闭消费者失败: group={}, topic={}, err={}", consumer.group(), consumer.topic(), e.getMessage());
            }
        }
        consumers.clear();
        log.info("MiniMQ 事件总线已停止");
    }

    @PreDestroy
    public void destroy() {
        admins.forEach(MiniMQAdminClient::close);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    /** 尽量晚启动（Web 端口先就绪），尽量早停止。 */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }
}
