package com.minimq.core;

import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.common.protocol.AckRequest;
import com.minimq.common.protocol.AckResponse;
import com.minimq.common.protocol.BrokerStats;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.GroupOffsetInfo;
import com.minimq.common.protocol.HealthInfo;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.NackRequest;
import com.minimq.common.protocol.NackResponse;
import com.minimq.common.protocol.ProduceResponse;
import com.minimq.common.protocol.PullRequest;
import com.minimq.common.protocol.PullResponse;
import com.minimq.common.protocol.RequeueRequest;
import com.minimq.common.protocol.TopicInfo;
import com.minimq.common.protocol.TopicStats;
import com.minimq.common.util.MessageId;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.delay.DelayService;
import com.minimq.core.delivery.ConsumerOffsetManager;
import com.minimq.core.delivery.PullSignal;
import com.minimq.core.delivery.TopicMetrics;
import com.minimq.core.store.MessageStore;
import com.minimq.core.store.TopicStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;

/**
 * MiniMQ Broker 内核门面：存储 + 投递 + 位点 + 延迟 + 统计。
 * <p>
 * 该类的所有方法都会被 HTTP 层调用，线程安全由各组件内部保证：
 * <ul>
 *     <li>写入/读取：队列级锁（LogQueue）</li>
 *     <li>位点：ConcurrentHashMap + append-only 文件</li>
 *     <li>长轮询：PullSignal（锁 + Condition）</li>
 * </ul>
 */
public class MiniMQBroker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MiniMQBroker.class);
    public static final String VERSION = "1.0.0";
    private static final Pattern NAME_PATTERN = Pattern.compile(MQConstants.NAME_PATTERN);

    private final BrokerConfig config;
    private final MessageStore messageStore;
    private final DelayService delayService;
    private final PendingDeliveries pendingDeliveries;
    private final ConsumerOffsetManager offsetManager;

    private final Map<String, PullSignal> pullSignals = new ConcurrentHashMap<>();
    private final Map<String, TopicMetrics> topicMetrics = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> roundRobinCounters = new ConcurrentHashMap<>();

    private final LongAdder totalProduceCount = new LongAdder();
    private final LongAdder totalProduceBytes = new LongAdder();
    private final LongAdder totalPulledCount = new LongAdder();
    private final LongAdder totalAckCount = new LongAdder();
    private final LongAdder totalNackCount = new LongAdder();
    private final LongAdder totalDlqCount = new LongAdder();

    private final long startTime = System.currentTimeMillis();

    /** 异步刷盘调度器（SYNC 模式下不启用） */
    private final ScheduledExecutorService flusher;

    public MiniMQBroker(BrokerConfig config) throws IOException {
        this.config = config;
        this.messageStore = new MessageStore(Path.of(config.dataDir), config);
        this.messageStore.init();
        this.delayService = new DelayService(100, 20);
        this.offsetManager = new ConsumerOffsetManager(Path.of(config.dataDir));
        this.flusher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "minimq-store-flusher");
            thread.setDaemon(true);
            return thread;
        });
        pendingDeliveries = new PendingDeliveries(delayService, (target, message, queue) -> {
            doAppend(target, queue, message);
            target.queue(queue).flush();
        });
        for (TopicInfo topic : messageStore.listTopics()) {
            pendingDeliveries.restore(messageStore.getTopic(topic.topic));
        }
        if (!config.syncFlush()) {
            flusher.scheduleWithFixedDelay(this::safeFlush, config.flushIntervalMs,
                    config.flushIntervalMs, TimeUnit.MILLISECONDS);
        }
        log.info("MiniMQ Broker 启动: version={}, dataDir={}, syncFlush={}, flushIntervalMs={}", VERSION,
                Path.of(config.dataDir).toAbsolutePath(), config.syncFlush(), config.flushIntervalMs);
    }

    private void safeFlush() {
        try {
            messageStore.flushAll();
            offsetManager.flush();
        } catch (Exception e) {
            log.warn("异步刷盘失败", e);
        }
    }

    // ------------------------------------------------------------------ Topic

    public TopicInfo createTopic(CreateTopicRequest request) {
        if (request == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "request must not be null");
        }
        validateName(request.topic, "topic");
        int queueCount = request.queueCount <= 0 ? config.defaultQueueCount : request.queueCount;
        if (queueCount > 64) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "queueCount must be <= 64");
        }
        int retentionHours = request.retentionHours <= 0 ? config.defaultRetentionHours : request.retentionHours;
        messageStore.createTopic(request.topic, queueCount, retentionHours);
        return messageStore.getTopic(request.topic).topicInfo();
    }

    public List<TopicInfo> listTopics() {
        return messageStore.listTopics();
    }

    public TopicInfo topicInfo(String topic) {
        return messageStore.getTopic(topic).topicInfo();
    }

    public void deleteTopic(String topic) {
        validateName(topic, "topic");
        messageStore.deleteTopic(topic);
        offsetManager.removeTopic(topic);
        pullSignals.keySet().removeIf(key -> key.startsWith(topic + ":"));
    }

    // ---------------------------------------------------------------- Produce

    public ProduceResponse produce(Message message) {
        validateMessage(message);
        TopicStore store = config.autoCreateTopic
                ? messageStore.getOrCreateTopic(message.topic)
                : messageStore.getTopic(message.topic);
        int queueId = resolveQueue(store, message);
        if (message.delayMs > 0) {
            if (message.delayMs > config.maxDelayMs) {
                throw new MiniMQException(ErrorCode.DELAY_TIME_EXCEEDED,
                        "delayMs exceeds max " + config.maxDelayMs + ": " + message.delayMs);
            }
            Message pending = new Message(message.topic, message.key, message.body);
            pending.retryCount = message.retryCount;
            pending.delayMs = 0;
            String msgId = MessageId.scheduledId(message.topic);
            pendingDeliveries.add(store, pending, queueId, message.delayMs);
            ProduceResponse response = new ProduceResponse();
            response.msgId = msgId;
            response.topic = message.topic;
            response.queueId = queueId;
            response.offset = -1;
            response.timestamp = System.currentTimeMillis() + message.delayMs;
            response.scheduled = true;
            return response;
        }
        return doAppend(store, queueId, message);
    }

    private ProduceResponse doAppend(TopicStore store, int queueId, Message message) {
        long timestamp = System.currentTimeMillis();
        long offset = store.append(queueId, message);
        TopicMetrics metrics = metricsFor(store.topic());
        metrics.produceCount.increment();
        long bodyBytes = message.body == null ? 0 : message.body.length;
        metrics.produceBytes.add(bodyBytes);
        totalProduceCount.increment();
        totalProduceBytes.add(bodyBytes);
        signalAppend(store.topic(), queueId);

        ProduceResponse response = new ProduceResponse();
        response.msgId = MessageId.of(store.topic(), queueId, offset);
        response.topic = store.topic();
        response.queueId = queueId;
        response.offset = offset;
        response.timestamp = timestamp;
        response.scheduled = false;
        return response;
    }

    private int resolveQueue(TopicStore store, Message message) {
        int queueCount = store.queueCount();
        if (message.queueId >= 0) {
            if (message.queueId >= queueCount) {
                throw new MiniMQException(ErrorCode.QUEUE_NOT_FOUND,
                        "queueId out of range: " + message.queueId + ", queueCount=" + queueCount);
            }
            return message.queueId;
        }
        if (message.key != null && !message.key.isEmpty()) {
            return Math.floorMod(message.key.hashCode(), queueCount);
        }
        AtomicInteger counter = roundRobinCounters.computeIfAbsent(store.topic(), k -> new AtomicInteger());
        return Math.floorMod(counter.getAndIncrement(), queueCount);
    }

    // ------------------------------------------------------------------- Pull

    public PullResponse pull(PullRequest request) {
        validatePull(request);
        TopicStore store = messageStore.getTopic(request.topic);
        if (request.queueId < 0 || request.queueId >= store.queueCount()) {
            throw new MiniMQException(ErrorCode.QUEUE_NOT_FOUND,
                    "queueId out of range: " + request.queueId + ", queueCount=" + store.queueCount());
        }
        int maxMessages = Math.max(1, Math.min(request.maxMessages, 512));
        long maxWaitMs = Math.max(0, Math.min(request.maxWaitMs, config.longPollMaxMs));
        long deadline = System.currentTimeMillis() + maxWaitMs;
        PullSignal signal = pullSignal(request.topic, request.queueId);

        while (true) {
            long committed = currentOffset(request.group, store, request.queueId);
            List<StoredMessage> messages = store.read(request.queueId, committed, maxMessages, 8L * 1024 * 1024);
            if (!messages.isEmpty()) {
                List<MessageVO> messageViews = new ArrayList<>(messages.size());
                for (StoredMessage message : messages) {
                    messageViews.add(message.toVO());
                }
                TopicMetrics metrics = metricsFor(request.topic);
                metrics.pulledCount.add(messageViews.size());
                totalPulledCount.add(messageViews.size());
                return PullResponse.of(messageViews);
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                return PullResponse.of(List.of());
            }
            try {
                signal.await(remaining, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return PullResponse.of(List.of());
            }
        }
    }

    private long currentOffset(String group, TopicStore store, int queueId) {
        long committed = offsetManager.getOffset(group, store.topic(), queueId);
        var queueInfo = store.queueInfo(queueId);
        if (committed < queueInfo.firstOffset) {
            log.warn("消费位点早于最早位点，重置: group={}, topic={}, queue={}, committed={}, firstOffset={}",
                    group, store.topic(), queueId, committed, queueInfo.firstOffset);
            return queueInfo.firstOffset;
        }
        if (committed > queueInfo.nextOffset) {
            log.warn("消费位点超过日志末尾，重置: group={}, topic={}, queue={}, committed={}, nextOffset={}",
                    group, store.topic(), queueId, committed, queueInfo.nextOffset);
            return queueInfo.nextOffset;
        }
        return committed;
    }

    // -------------------------------------------------------------------- ACK

    public AckResponse ack(AckRequest request) {
        if (request == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "request must not be null");
        }
        validateName(request.group, "group");
        validateName(request.topic, "topic");
        TopicStore store = messageStore.getTopic(request.topic);
        if (request.queueId < 0 || request.queueId >= store.queueCount()) {
            throw new MiniMQException(ErrorCode.QUEUE_NOT_FOUND, "queueId out of range: " + request.queueId);
        }
        long nextOffset = store.queueInfo(request.queueId).nextOffset;
        long committed = offsetManager.commit(request.group, request.topic, request.queueId,
                Math.min(request.offset + 1, nextOffset));
        metricsFor(request.topic).ackCount.increment();
        totalAckCount.increment();
        return new AckResponse(committed);
    }

    public NackResponse nack(NackRequest request) {
        if (request == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "request must not be null");
        }
        validateName(request.group, "group");
        validateName(request.topic, "topic");
        TopicStore store = messageStore.getTopic(request.topic);
        if (request.queueId < 0 || request.queueId >= store.queueCount()) {
            throw new MiniMQException(ErrorCode.QUEUE_NOT_FOUND, "queueId out of range: " + request.queueId);
        }
        StoredMessage message = store.readOne(request.queueId, request.offset);
        int retryCount = message.retryCount + 1;
        TopicMetrics metrics = metricsFor(request.topic);
        long committed;
        String action;
        long nextDelayMs = 0;

        if (retryCount > config.maxRetryTimes) {
            String dlqTopic = MessageId.toDeadLetterTopic(request.topic);
            TopicStore dlqStore = messageStore.getOrCreateTopic(dlqTopic);
            Message dlqMessage = new Message(dlqTopic, message.key, message.body);
            dlqMessage.retryCount = retryCount;
            doAppend(dlqStore, Math.floorMod(request.queueId, dlqStore.queueCount()), dlqMessage);
            dlqStore.queue(Math.floorMod(request.queueId, dlqStore.queueCount())).flush();
            committed = offsetManager.commit(request.group, request.topic, request.queueId,
                    request.offset + 1);
            action = "DLQ";
            metrics.dlqCount.increment();
            totalDlqCount.increment();
            log.warn("消息进入死信队列: group={}, topic={}, queue={}, offset={}, retryCount={}, reason={}",
                    request.group, request.topic, request.queueId, request.offset, retryCount, request.reason);
        } else {
            nextDelayMs = Math.min(60_000L, config.retryBaseDelayMs * (1L << (retryCount - 1)));
            Message retryMessage = new Message(request.topic, message.key, message.body);
            retryMessage.retryCount = retryCount;
            pendingDeliveries.add(store, retryMessage, request.queueId, nextDelayMs);
            committed = offsetManager.commit(request.group, request.topic, request.queueId,
                    request.offset + 1);
            action = "RETRY";
            log.info("消息消费失败，{}ms 后重试: group={}, topic={}, queue={}, offset={}, retryCount={}, reason={}",
                    nextDelayMs, request.group, request.topic, request.queueId, request.offset, retryCount,
                    request.reason);
        }
        metrics.nackCount.increment();
        totalNackCount.increment();
        return new NackResponse(action, retryCount, nextDelayMs, committed);
    }

    // --------------------------------------------------------------- 查询/管理

    public MessageVO getMessage(String topic, int queueId, long offset) {
        validateName(topic, "topic");
        return messageStore.getTopic(topic).readOne(queueId, offset).toVO();
    }

    public List<MessageVO> searchMessages(String topic, String key, Long timestamp, int limit) {
        validateName(topic, "topic");
        int max = Math.max(1, Math.min(limit, 500));
        TopicStore store = messageStore.getTopic(topic);
        List<MessageVO> result = new ArrayList<>();
        if (key != null && !key.isBlank()) {
            for (int queueId = 0; queueId < store.queueCount() && result.size() < max; queueId++) {
                for (StoredMessage message : store.searchByKey(queueId, key, max - result.size())) {
                    if (result.size() >= max) {
                        break;
                    }
                    result.add(message.toVO());
                }
            }
            return result;
        }
        if (timestamp != null && timestamp > 0) {
            for (int queueId = 0; queueId < store.queueCount() && result.size() < max; queueId++) {
                for (StoredMessage message : store.readByTimestamp(queueId, timestamp,
                        max - result.size(), 8L * 1024 * 1024)) {
                    if (result.size() >= max) {
                        break;
                    }
                    result.add(message.toVO());
                }
            }
            return result;
        }
        // 无过滤条件：返回每个队列尾部最近的消息
        for (int queueId = 0; queueId < store.queueCount() && result.size() < max; queueId++) {
            var queueInfo = store.queueInfo(queueId);
            long start = Math.max(queueInfo.firstOffset, queueInfo.nextOffset - max);
            for (StoredMessage message : store.read(queueId, start, max - result.size(),
                    8L * 1024 * 1024)) {
                if (result.size() >= max) {
                    break;
                }
                result.add(message.toVO());
            }
        }
        return result;
    }

    public List<MessageVO> deadLetterMessages(String sourceTopic, int limit) {
        validateName(sourceTopic, "topic");
        String dlqTopic = MessageId.toDeadLetterTopic(sourceTopic);
        if (!messageStore.exists(dlqTopic)) {
            return List.of();
        }
        int max = Math.max(1, Math.min(limit, 500));
        TopicStore store = messageStore.getTopic(dlqTopic);
        List<MessageVO> result = new ArrayList<>();
        for (int queueId = 0; queueId < store.queueCount() && result.size() < max; queueId++) {
            var queueInfo = store.queueInfo(queueId);
            long start = Math.max(queueInfo.firstOffset, queueInfo.nextOffset - max);
            for (StoredMessage message : store.read(queueId, start, max - result.size(),
                    8L * 1024 * 1024)) {
                if (result.size() >= max) {
                    break;
                }
                result.add(message.toVO());
            }
        }
        return result;
    }

    public ProduceResponse requeue(RequeueRequest request) {
        if (request == null || request.dlqTopic == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "dlqTopic must not be null");
        }
        if (!MessageId.isDeadLetterTopic(request.dlqTopic)) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "not a dead letter topic: " + request.dlqTopic);
        }
        TopicStore dlqStore = messageStore.getTopic(request.dlqTopic);
        StoredMessage deadMessage = dlqStore.readOne(request.queueId, request.offset);
        String sourceTopic = MessageId.sourceTopicOfDeadLetter(request.dlqTopic);
        Message message = new Message(sourceTopic, deadMessage.key, deadMessage.body);
        message.delayMs = Math.max(0, request.delayMs);
        log.info("死信重投: dlqTopic={}, queue={}, offset={} -> topic={}",
                request.dlqTopic, request.queueId, request.offset, sourceTopic);
        return produce(message);
    }

    public List<GroupOffsetInfo> offsets(String group, String topic) {
        validateName(group, "group");
        validateName(topic, "topic");
        TopicStore store = messageStore.getTopic(topic);
        List<GroupOffsetInfo> result = new ArrayList<>(store.queueCount());
        for (int queueId = 0; queueId < store.queueCount(); queueId++) {
            var queueInfo = store.queueInfo(queueId);
            GroupOffsetInfo info = new GroupOffsetInfo();
            info.group = group;
            info.topic = topic;
            info.queueId = queueId;
            info.committedOffset = offsetManager.getOffset(group, topic, queueId);
            info.maxOffset = queueInfo.nextOffset;
            info.lag = Math.max(0, info.maxOffset - info.committedOffset);
            result.add(info);
        }
        return result;
    }

    public BrokerStats stats() {
        BrokerStats stats = new BrokerStats();
        stats.startTime = startTime;
        stats.uptimeMs = System.currentTimeMillis() - startTime;
        stats.flushMode = config.flushMode;
        stats.dataDir = Path.of(config.dataDir).toAbsolutePath().toString();
        stats.version = VERSION;
        stats.totalProduceCount = totalProduceCount.sum();
        stats.totalProduceBytes = totalProduceBytes.sum();
        stats.totalPulledCount = totalPulledCount.sum();
        stats.totalAckCount = totalAckCount.sum();
        stats.totalNackCount = totalNackCount.sum();
        stats.totalDlqCount = totalDlqCount.sum();
        stats.connectedWaiters = pullSignals.values().stream().mapToInt(PullSignal::waiters).sum();

        List<String> groups = offsetManager.groups();
        for (TopicInfo topicInfo : messageStore.listTopics()) {
            TopicStats topicStats = new TopicStats();
            topicStats.topic = topicInfo.topic;
            topicStats.queueCount = topicInfo.queueCount;
            topicStats.queues = topicInfo.queues;
            TopicMetrics metrics = topicMetrics.get(topicInfo.topic);
            if (metrics != null) {
                topicStats.produceCount = metrics.produceCount.sum();
                topicStats.produceBytes = metrics.produceBytes.sum();
                topicStats.pulledCount = metrics.pulledCount.sum();
                topicStats.ackCount = metrics.ackCount.sum();
                topicStats.nackCount = metrics.nackCount.sum();
                topicStats.dlqCount = metrics.dlqCount.sum();
            }
            for (String group : groups) {
                Map<Integer, Long> committed = offsetManager.offsetsOf(group, topicInfo.topic);
                if (committed.isEmpty()) {
                    continue;
                }
                for (var queueInfo : topicInfo.queues) {
                    GroupOffsetInfo info = new GroupOffsetInfo();
                    info.group = group;
                    info.topic = topicInfo.topic;
                    info.queueId = queueInfo.queueId;
                    info.committedOffset = committed.getOrDefault(queueInfo.queueId, 0L);
                    info.maxOffset = queueInfo.nextOffset;
                    info.lag = Math.max(0, queueInfo.nextOffset - info.committedOffset);
                    topicStats.groups.add(info);
                }
            }
            stats.topics.add(topicStats);
            if (MessageId.isDeadLetterTopic(topicInfo.topic)) {
                stats.deadLetterTopics.add(topicInfo.topic);
            }
        }
        return stats;
    }

    public HealthInfo health() {
        HealthInfo info = new HealthInfo();
        info.status = "UP";
        info.version = VERSION;
        info.startTime = startTime;
        info.uptimeMs = System.currentTimeMillis() - startTime;
        info.topicCount = messageStore.topicCount();
        return info;
    }

    // ---------------------------------------------------------------- 内部工具

    private void validateMessage(Message message) {
        if (message == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "message must not be null");
        }
        validateName(message.topic, "topic");
        if (message.body == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "body must not be null");
        }
        if (message.body.length > MQConstants.MAX_MESSAGE_BODY_BYTES) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "body too large: " + message.body.length);
        }
        if (message.delayMs < 0) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "delayMs must be >= 0");
        }
    }

    private void validatePull(PullRequest request) {
        if (request == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "request must not be null");
        }
        validateName(request.group, "group");
        validateName(request.topic, "topic");
    }

    private void validateName(String value, String field) {
        if (value == null || value.isBlank() || !NAME_PATTERN.matcher(value).matches()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST,
                    "invalid " + field + ": " + value + ", pattern=" + MQConstants.NAME_PATTERN);
        }
    }

    private TopicMetrics metricsFor(String topic) {
        return topicMetrics.computeIfAbsent(topic, k -> new TopicMetrics());
    }

    private PullSignal pullSignal(String topic, int queueId) {
        return pullSignals.computeIfAbsent(topic + ":" + queueId, k -> new PullSignal());
    }

    private void signalAppend(String topic, int queueId) {
        PullSignal signal = pullSignals.get(topic + ":" + queueId);
        if (signal != null) {
            signal.signal();
        }
    }

    /** Broker 停止前刷盘 */
    public void flush() {
        messageStore.flushAll();
        offsetManager.flush();
    }

    @Override
    public void close() {
        log.info("MiniMQ Broker 正在关闭...");
        // Do not interrupt FileChannel.force(): an interrupt can close the channel.
        flusher.shutdown();
        boolean interrupted=false;
        while (!flusher.isTerminated()) {
            try {
                flusher.awaitTermination(1,TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                interrupted=true;
            }
        }
        delayService.close();
        try {
            messageStore.flushAll();
        } catch (Exception e) {
            log.warn("关闭前刷盘失败", e);
        }
        messageStore.close();
        offsetManager.close();
        if(interrupted) Thread.currentThread().interrupt();
        log.info("MiniMQ Broker 已关闭");
    }
}
