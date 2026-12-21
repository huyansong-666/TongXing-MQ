package com.minimq.broker;

import com.minimq.client.MiniMQAdminClient;
import com.minimq.client.MiniMQClientConfig;
import com.minimq.client.MiniMQConsumer;
import com.minimq.client.MiniMQProducer;
import com.minimq.common.protocol.BrokerStats;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.GroupOffsetInfo;
import com.minimq.common.protocol.MessageVO;
import com.minimq.core.config.BrokerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端集成测试：真实启动 Broker HTTP 服务，用客户端 SDK 完成生产、消费、位点提交、检索、重启恢复。
 */
class BrokerHttpIntegrationTest {

    @TempDir
    Path tempDir;

    private BrokerConfig config() {
        BrokerConfig config = new BrokerConfig();
        config.dataDir = tempDir.resolve("broker").toString();
        config.httpPort = 0; // 随机端口，避免测试冲突
        config.flushMode = "ASYNC";
        config.flushIntervalMs = 50;
        config.cleanupIntervalMs = 3_600_000;
        config.maxSegmentBytes = 4 * 1024 * 1024;
        config.maxRetryTimes = 1;
        config.retryBaseDelayMs = 100;
        return config;
    }

    private void createTopic(MiniMQAdminClient admin, String topic, int queues) {
        CreateTopicRequest request = new CreateTopicRequest();
        request.topic = topic;
        request.queueCount = queues;
        request.retentionHours = 24;
        admin.createTopic(request);
    }

    private boolean waitUntil(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (condition.getAsBoolean()) {
                    return true;
                }
            } catch (Exception ignored) {
                // retry
            }
            Thread.sleep(50);
        }
        try {
            return condition.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void shouldRunEndToEndOverHttp() throws Exception {
        try (BrokerServer server = new BrokerServer(config())) {
            server.start();
            String url = "http://127.0.0.1:" + server.port();
            MiniMQClientConfig clientConfig = MiniMQClientConfig.of(url);
            MiniMQAdminClient admin = new MiniMQAdminClient(clientConfig);
            MiniMQProducer producer = new MiniMQProducer(clientConfig);
            try {
                createTopic(admin, "http-topic", 1);
                List<String> received = Collections.synchronizedList(new ArrayList<>());
                java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(3);
                MiniMQConsumer realConsumer = new MiniMQConsumer(clientConfig, "http-group", "http-topic",
                        List.of(0), 16, 500, message -> {
                    received.add(message.bodyUtf8());
                    latch.countDown();
                });
                try {
                    for (int i = 0; i < 3; i++) {
                        producer.send("http-topic", "k" + i, "m" + i);
                    }
                    realConsumer.start();
                    assertTrue(latch.await(10, java.util.concurrent.TimeUnit.SECONDS), "应在 10s 内消费完 3 条消息");
                    assertEquals(List.of("m0", "m1", "m2"), received);

                    assertTrue(waitUntil(() -> admin.listOffsets("http-group", "http-topic")
                            .get(0).committedOffset == 3, 5000), "消费位点应该提交到 3");
                    List<GroupOffsetInfo> offsets = admin.listOffsets("http-group", "http-topic");
                    assertEquals(3, offsets.get(0).committedOffset);
                    assertEquals(3, offsets.get(0).maxOffset);
                    assertEquals(0, offsets.get(0).lag);
                } finally {
                    realConsumer.close();
                }

                assertEquals("UP", admin.health().status);
                BrokerStats stats = admin.stats();
                assertNotNull(stats);
                assertTrue(stats.totalProduceCount >= 3);
                assertTrue(stats.topics.stream().anyMatch(t -> "http-topic".equals(t.topic)));
            } finally {
                producer.close();
                admin.close();
            }
        }
    }

    @Test
    void shouldSearchMessagesAndRecoverAfterRestart() throws Exception {
        BrokerConfig config = config();
        String url;
        try (BrokerServer server = new BrokerServer(config())) {
            server.start();
            url = "http://127.0.0.1:" + server.port();
            MiniMQAdminClient admin = new MiniMQAdminClient(MiniMQClientConfig.of(url));
            MiniMQProducer producer = new MiniMQProducer(MiniMQClientConfig.of(url));
            try {
                createTopic(admin, "search-topic", 4);
                producer.send("search-topic", "order-1", "payload-1");
                producer.send("search-topic", "order-2", "payload-2");
                producer.send("search-topic", "order-1", "payload-3");

                List<MessageVO> byKey = admin.searchMessages("search-topic", "order-1", null, 10);
                assertEquals(2, byKey.size(), "按 key 检索应返回 2 条");

                List<MessageVO> latest = admin.searchMessages("search-topic", null, null, 10);
                assertEquals(3, latest.size(), "不带条件时应返回所有消息");
                MessageVO message = latest.get(0);
                assertNotNull(message.msgId);
                MessageVO single = admin.getMessage("search-topic", message.queueId, message.offset);
                assertEquals(message.msgId, single.msgId);
                assertEquals(message.bodyBase64, single.bodyBase64);

                assertFalse(admin.listTopics().isEmpty());
            } finally {
                producer.close();
                admin.close();
            }
        }

        // 重启 Broker，验证消息与 offset 从磁盘恢复
        try (BrokerServer restarted = new BrokerServer(config)) {
            restarted.start();
            MiniMQAdminClient admin = new MiniMQAdminClient(MiniMQClientConfig.of(
                    "http://127.0.0.1:" + restarted.port()));
            try {
                List<MessageVO> restored = admin.searchMessages("search-topic", null, null, 10);
                assertEquals(3, restored.size(), "重启后应能恢复全部消息");
                assertEquals("search-topic", admin.listTopics().get(0).topic);
                assertNotNull(admin.health());
            } finally {
                admin.close();
            }
        }
    }
}
