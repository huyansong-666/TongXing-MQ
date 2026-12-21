package com.minimq.core;

import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.protocol.AckRequest;
import com.minimq.common.protocol.BrokerStats;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.NackRequest;
import com.minimq.common.protocol.NackResponse;
import com.minimq.common.protocol.ProduceResponse;
import com.minimq.common.protocol.PullRequest;
import com.minimq.common.protocol.PullResponse;
import com.minimq.common.protocol.RequeueRequest;
import com.minimq.core.config.BrokerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniMQBrokerTest {

    @TempDir
    Path tempDir;

    private BrokerConfig config() {
        BrokerConfig config = new BrokerConfig();
        config.dataDir = tempDir.resolve("broker").toString();
        config.flushMode = "ASYNC";
        config.flushIntervalMs = 100;
        config.cleanupIntervalMs = 3_600_000;
        config.maxRetryTimes = 1;
        config.retryBaseDelayMs = 50;
        return config;
    }

    private void createTopic(MiniMQBroker broker, String topic, int queues) {
        CreateTopicRequest request = new CreateTopicRequest();
        request.topic = topic;
        request.queueCount = queues;
        request.retentionHours = 24;
        broker.createTopic(request);
    }

    private PullRequest pullRequest(String group, String topic, int queueId, int maxMessages, long maxWaitMs) {
        PullRequest request = new PullRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.maxMessages = maxMessages;
        request.maxWaitMs = maxWaitMs;
        return request;
    }

    private AckRequest ackRequest(String group, String topic, int queueId, long offset) {
        AckRequest request = new AckRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.offset = offset;
        return request;
    }

    private NackRequest nackRequest(String group, String topic, int queueId, long offset) {
        NackRequest request = new NackRequest();
        request.group = group;
        request.topic = topic;
        request.queueId = queueId;
        request.offset = offset;
        request.reason = "test";
        return request;
    }

    @Test
    void shouldRestorePendingRetryAfterRestart() throws IOException {
        BrokerConfig config = config();
        config.retryBaseDelayMs = 1000;
        try (MiniMQBroker broker = new MiniMQBroker(config)) {
            createTopic(broker, "recover-retry", 1);
            broker.produce(Message.of("recover-retry", "key", "payload"));
            broker.nack(nackRequest("reader", "recover-retry", 0, 0));
        }
        try (MiniMQBroker broker = new MiniMQBroker(config)) {
            PullResponse response = broker.pull(pullRequest("reader", "recover-retry", 0, 1, 5000));
            assertEquals(1, response.count);
            assertEquals(1, response.messages.get(0).retryCount);
            assertEquals("payload", response.messages.get(0).bodyUtf8());
        }
    }

    @Test
    void shouldProducePullAckAndRedeliverUnackedMessage() throws IOException {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            createTopic(broker, "t1", 1);
            ProduceResponse produced = broker.produce(new Message("t1", "k", "hello".getBytes(StandardCharsets.UTF_8)));
            assertEquals(0, produced.offset);
            assertEquals("t1:0:0", produced.msgId);

            PullResponse first = broker.pull(pullRequest("g1", "t1", 0, 10, 200));
            assertEquals(1, first.count);
            assertEquals("hello", first.messages.get(0).bodyUtf8());

            // 未 ACK：同一条消息会被再次投递（至少一次语义）
            PullResponse again = broker.pull(pullRequest("g1", "t1", 0, 10, 200));
            assertEquals(1, again.count);

            broker.ack(ackRequest("g1", "t1", 0, 0));
            assertEquals(0, broker.pull(pullRequest("g1", "t1", 0, 10, 100)).count);
        }
    }

    @Test
    void shouldWakeUpLongPollingConsumerWhenMessageArrives() throws Exception {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            createTopic(broker, "t2", 1);
            Thread producer = new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                broker.produce(new Message("t2", "k", "long-poll".getBytes(StandardCharsets.UTF_8)));
            });
            long start = System.currentTimeMillis();
            producer.start();
            PullResponse response = broker.pull(pullRequest("g2", "t2", 0, 10, 5000));
            long elapsed = System.currentTimeMillis() - start;

            assertEquals(1, response.count);
            assertEquals("long-poll", response.messages.get(0).bodyUtf8());
            assertTrue(elapsed >= 250, "不应该提前返回: " + elapsed);
            assertTrue(elapsed < 3000, "长轮询应在消息到达后立即返回: " + elapsed);
            producer.join(2000);
        }
    }

    @Test
    void shouldDeliverDelayedMessage() throws Exception {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            createTopic(broker, "t3", 1);
            Message message = new Message("t3", "k", "delayed".getBytes(StandardCharsets.UTF_8));
            message.delayMs = 300;
            ProduceResponse response = broker.produce(message);
            assertTrue(response.scheduled);
            assertEquals(-1, response.offset);

            assertEquals(0, broker.pull(pullRequest("g3", "t3", 0, 10, 100)).count);
            Thread.sleep(600);
            PullResponse delivered = broker.pull(pullRequest("g3", "t3", 0, 10, 2000));
            assertEquals(1, delivered.count);
            assertEquals("delayed", delivered.messages.get(0).bodyUtf8());
        }
    }

    @Test
    void shouldRetryThenMoveToDeadLetterQueue() throws Exception {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            createTopic(broker, "t4", 1);
            broker.produce(new Message("t4", "order-x", "payload".getBytes(StandardCharsets.UTF_8)));

            NackResponse retry = broker.nack(nackRequest("g4", "t4", 0, 0));
            assertEquals("RETRY", retry.action);
            assertEquals(1, retry.retryCount);
            assertTrue(retry.nextDelayMs > 0);

            Thread.sleep(250);
            PullResponse redelivered = broker.pull(pullRequest("g4", "t4", 0, 10, 2000));
            assertEquals(1, redelivered.count);
            assertEquals(1, redelivered.messages.get(0).retryCount);
            long retryOffset = redelivered.messages.get(0).offset;

            NackResponse dlq = broker.nack(nackRequest("g4", "t4", 0, retryOffset));
            assertEquals("DLQ", dlq.action);

            List<MessageVO> deadLetters = broker.deadLetterMessages("t4", 10);
            assertEquals(1, deadLetters.size());
            assertEquals("payload", deadLetters.get(0).bodyUtf8());

            // 死信重投回原 Topic
            RequeueRequest requeue = new RequeueRequest();
            requeue.dlqTopic = "%DLQ%t4";
            requeue.queueId = deadLetters.get(0).queueId;
            requeue.offset = deadLetters.get(0).offset;
            ProduceResponse requeued = broker.requeue(requeue);
            assertEquals("t4", requeued.topic);
        }
    }

    @Test
    void shouldRejectInvalidTopicNameAndMissingTopic() throws IOException {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            Message invalid = new Message("bad topic name!", "k", "x".getBytes(StandardCharsets.UTF_8));
            assertThrows(MiniMQException.class, () -> broker.produce(invalid));
            assertThrows(MiniMQException.class,
                    () -> broker.pull(pullRequest("g", "not-exists", 0, 1, 10)));
        }
    }

    @Test
    void shouldExposeStats() throws IOException {
        try (MiniMQBroker broker = new MiniMQBroker(config())) {
            createTopic(broker, "t5", 2);
            for (int i = 0; i < 3; i++) {
                broker.produce(new Message("t5", "k" + i, ("m" + i).getBytes(StandardCharsets.UTF_8)));
            }
            assertNotNull(broker.health());
            assertEquals("UP", broker.health().status);

            BrokerStats stats = broker.stats();
            assertEquals(3, stats.totalProduceCount);
            assertTrue(stats.topics.stream().anyMatch(t -> "t5".equals(t.topic)));
            assertEquals(2, stats.topics.stream().filter(t -> "t5".equals(t.topic)).findFirst().orElseThrow().queueCount);
        }
    }
}
