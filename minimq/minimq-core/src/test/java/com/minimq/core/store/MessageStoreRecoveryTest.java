package com.minimq.core.store;

import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.core.config.BrokerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MessageStoreRecoveryTest {

    @TempDir
    Path tempDir;

    private BrokerConfig config() {
        BrokerConfig config = new BrokerConfig();
        config.dataDir = tempDir.resolve("store").toString();
        config.flushMode = "ASYNC";
        config.flushIntervalMs = 50;
        config.maxSegmentBytes = 64 * 1024 * 1024;
        config.cleanupIntervalMs = 3_600_000;
        return config;
    }

    @Test
    void shouldRecoverTopicsAndMessagesAfterRestart() throws IOException {
        BrokerConfig config = config();
        Path root = Path.of(config.dataDir);

        MessageStore store = new MessageStore(root, config);
        store.init();
        store.createTopic("orders", 2, 24);
        TopicStore topic = store.getTopic("orders");
        topic.append(0, new Message("orders", "k1", "m1".getBytes(StandardCharsets.UTF_8)));
        topic.append(0, new Message("orders", "k2", "m2".getBytes(StandardCharsets.UTF_8)));
        topic.append(1, new Message("orders", "k3", "m3".getBytes(StandardCharsets.UTF_8)));
        store.close();

        MessageStore reopened = new MessageStore(root, config);
        reopened.init();
        TopicStore recovered = reopened.getTopic("orders");
        assertEquals(2, recovered.queueCount());
        assertEquals(2, recovered.queueInfo(0).nextOffset);
        assertEquals(1, recovered.queueInfo(1).nextOffset);
        List<StoredMessage> queue0 = recovered.read(0, 0, 10, 1024 * 1024);
        assertEquals(2, queue0.size());
        assertEquals("m1", queue0.get(0).bodyUtf8());
        assertEquals("m2", queue0.get(1).bodyUtf8());
        assertEquals("m3", recovered.readOne(1, 0).bodyUtf8());
        reopened.close();
    }

    @Test
    void shouldTruncateCorruptedTailAndKeepValidMessages() throws IOException {
        BrokerConfig config = config();
        Path root = Path.of(config.dataDir);
        MessageStore store = new MessageStore(root, config);
        store.init();
        store.createTopic("t-corrupt", 1, 24);
        TopicStore topic = store.getTopic("t-corrupt");
        for (int i = 0; i < 5; i++) {
            topic.append(0, new Message("t-corrupt", "k" + i, ("body-" + i).getBytes(StandardCharsets.UTF_8)));
        }
        store.close();

        Path logFile = root.resolve("topics/t-corrupt/q-0/00000000000000000000.log");
        Files.write(logFile, new byte[32], StandardOpenOption.APPEND);

        MessageStore reopened = new MessageStore(root, config);
        reopened.init();
        TopicStore recovered = reopened.getTopic("t-corrupt");
        assertEquals(5, recovered.queueInfo(0).nextOffset);
        assertEquals(5, recovered.read(0, 0, 100, 1024 * 1024).size());
        reopened.close();
    }

    @Test
    void shouldRejectDuplicateTopic() throws IOException {
        BrokerConfig config = config();
        MessageStore store = new MessageStore(Path.of(config.dataDir), config);
        store.init();
        store.createTopic("dup", 1, 24);
        assertThrows(MiniMQException.class, () -> store.createTopic("dup", 2, 24));
        store.close();
    }

    @Test
    void shouldAutoCreateTopicWithDefaultQueues() throws IOException {
        BrokerConfig config = config();
        config.defaultQueueCount = 3;
        MessageStore store = new MessageStore(Path.of(config.dataDir), config);
        store.init();
        TopicStore created = store.getOrCreateTopic("auto-topic");
        assertEquals(3, created.queueCount());
        assertEquals(3, store.listTopics().get(0).queueCount);
        store.close();
    }
}

