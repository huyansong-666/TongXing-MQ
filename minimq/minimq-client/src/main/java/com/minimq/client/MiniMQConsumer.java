package com.minimq.client;

import com.minimq.client.http.HttpClientWrapper;
import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.protocol.AckRequest;
import com.minimq.common.protocol.AckResponse;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.NackRequest;
import com.minimq.common.protocol.NackResponse;
import com.minimq.common.protocol.PullRequest;
import com.minimq.common.protocol.PullResponse;
import com.minimq.common.protocol.TopicInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.minimq.common.protocol.GroupLease;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * 消费者：每个队列一个虚拟线程执行"长轮询拉取 -> 回调 -> ACK/NACK"循环。
 * <p>
 * 语义：至少一次投递。回调抛异常时 NACK，由 Broker 按次数重试，超限进入死信队列。
 */
public class MiniMQConsumer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MiniMQConsumer.class);

    private final MiniMQClientConfig clientConfig;
    private final String group;
    private final String topic;
    private final List<Integer> explicitQueueIds;
    private final int pollSize;
    private final long longPollMs;
    private final MessageListener listener;

    private final HttpClientWrapper http;
    private final MiniMQAdminClient adminClient;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final String memberId=java.util.UUID.randomUUID().toString();
    private volatile GroupLease lease=new GroupLease("",List.of());

    private void heartbeat(){
        while(running.get()){
            try{
                lease=http.post(MQConstants.API_V1+"/group/heartbeat",
                    new GroupLease.Beat(group,topic,memberId),GroupLease.class);
            }catch(Exception e){
                lease=new GroupLease("",List.of());
                if(running.get()) log.warn("heartbeat failed: {}",e.getMessage());
            }
            sleepQuietly(2000);
        }
    }

    private final AtomicBoolean running = new AtomicBoolean(false);

    private final LongAdder pulledCounter = new LongAdder();
    private final LongAdder ackedCounter = new LongAdder();
    private final LongAdder nackedCounter = new LongAdder();

    public MiniMQConsumer(MiniMQClientConfig clientConfig, String group, String topic,
                          List<Integer> queueIds, int pollSize, long longPollMs, MessageListener listener) {
        if (group == null || group.isBlank()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "consumer group must not be blank");
        }
        if (topic == null || topic.isBlank()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "topic must not be blank");
        }
        if (listener == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "listener must not be null");
        }
        this.clientConfig = clientConfig;
        this.group = group;
        this.topic = topic;
        if(clientConfig.coordinated && queueIds!=null && !queueIds.isEmpty())
            throw new IllegalArgumentException("cannot mix explicit queues and automatic assignment");
        this.explicitQueueIds = queueIds == null ? List.of() : List.copyOf(queueIds);
        this.pollSize = Math.max(1, pollSize);
        this.longPollMs = Math.max(0, longPollMs);
        this.listener = listener;
        // 长轮询会占用连接，请求超时必须大于挂起时间
        this.http = new HttpClientWrapper(clientConfig.brokerUrl, clientConfig.connectTimeoutMs,
                (int) Math.max(clientConfig.requestTimeoutMs, longPollMs + 5_000), clientConfig.retryTimes,
                clientConfig.retryBackoffMs);
        this.adminClient = new MiniMQAdminClient(clientConfig);
    }

    public MiniMQConsumer(MiniMQClientConfig clientConfig, String group, String topic, MessageListener listener) {
        this(clientConfig, group, topic, List.of(), MQConstants.DEFAULT_PULL_MAX_MESSAGES,
                MQConstants.DEFAULT_PULL_MAX_WAIT_MS, listener);
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if(clientConfig.coordinated) workers.submit(this::heartbeat);
        workers.submit(this::bootstrap);
        log.info("MiniMQ consumer starting: group={}, topic={}, queues={}, pollSize={}, longPollMs={}",
                group, topic, explicitQueueIds.isEmpty() ? "ALL" : explicitQueueIds, pollSize, longPollMs);
    }

    private void bootstrap() {
        while (running.get()) {
            List<Integer> queues = resolveQueues();
            if (queues != null) {
                for (int queueId : queues) {
                    workers.submit(() -> pollLoop(queueId));
                }
                log.info("MiniMQ consumer started: group={}, topic={}, queues={}", group, topic, queues);
                return;
            }
            sleepQuietly(2000);
        }
    }

    /** 返回 null 表示 Broker 暂不可用，稍后重试 */
    private List<Integer> resolveQueues() {
        if (!explicitQueueIds.isEmpty()) {
            return explicitQueueIds;
        }
        try {
            TopicInfo info = adminClient.getTopic(topic);
            if (info != null && info.queues != null && !info.queues.isEmpty()) {
                List<Integer> ids = new ArrayList<>();
                info.queues.forEach(q -> ids.add(q.queueId));
                return ids;
            }
        } catch (Exception e) {
            log.warn("获取 topic 队列信息失败（Broker 可能尚未启动），2s 后重试: group={}, topic={}, error={}",
                    group, topic, e.getMessage());
        }
        return null;
    }

    private void pollLoop(int queueId) {
        int consecutiveFailures = 0;
        while (running.get()) {
            try {
                GroupLease current=lease;
                if(clientConfig.coordinated && !current.queues().contains(queueId)){
                    sleepQuietly(150);
                    continue;
                }
                String generation=clientConfig.coordinated ? current.generation() : null;
                PullResponse response = pull(queueId,generation);
                consecutiveFailures = 0;
                if (response == null || response.messages == null || response.messages.isEmpty()) {
                    continue;
                }
                for (MessageVO message : response.messages) {
                    if(clientConfig.coordinated && !lease.generation().equals(generation)) break;
                    pulledCounter.increment();
                    try {
                        listener.onMessage(message);
                    } catch (Exception e) {
                        nack(queueId,message.offset,e.getMessage(),generation);
                        nackedCounter.increment();
                        continue;
                    }
                    // An ACK transport failure must not turn successful processing into a NACK.
                    ack(queueId,message.offset,generation);
                    ackedCounter.increment();
                }
            } catch (MiniMQException e) {
                if (!running.get()) {
                    break;
                }
                consecutiveFailures++;
                log.warn("拉取失败（第 {} 次）: group={}, topic={}, queue={}, error={}",
                        consecutiveFailures, group, topic, queueId, e.getMessage());
                sleepQuietly(Math.min(5_000, 500L * consecutiveFailures));
            } catch (Exception e) {
                if (!running.get()) {
                    break;
                }
                log.error("消费循环异常: group={}, topic={}, queue={}", group, topic, queueId, e);
                sleepQuietly(1_000);
            }
        }
    }

    private PullResponse pull(int queueId, String generation) {
        PullRequest request = new PullRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.generation=generation;
        request.memberId=generation==null ? null : memberId;
        request.maxMessages = pollSize;
        request.maxWaitMs = longPollMs;
        return http.post(MQConstants.API_V1 + "/pull", request, PullResponse.class);
    }

    private void ack(int queueId, long offset, String generation) {
        AckRequest request = new AckRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.generation=generation;
        request.memberId=generation==null ? null : memberId;
        request.offset = offset;
        http.post(MQConstants.API_V1 + "/ack", request, AckResponse.class);
    }

    private void nack(int queueId, long offset, String reason, String generation) {
        NackRequest request = new NackRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.generation=generation;
        request.memberId=generation==null ? null : memberId;
        request.offset = offset;
        request.reason = reason;
        http.post(MQConstants.API_V1 + "/nack", request, NackResponse.class);
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        workers.shutdownNow();
        try {
            workers.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log.info("MiniMQ consumer stopped: group={}, topic={}", group, topic);
    }

    public boolean isRunning() {
        return running.get();
    }

    public long pulledCount() {
        return pulledCounter.sum();
    }

    public long ackedCount() {
        return ackedCounter.sum();
    }

    public long nackedCount() {
        return nackedCounter.sum();
    }

    public String group() {
        return group;
    }

    public String topic() {
        return topic;
    }

    @Override
    public void close() {
        stop();
        http.close();
        adminClient.close();
    }
}
