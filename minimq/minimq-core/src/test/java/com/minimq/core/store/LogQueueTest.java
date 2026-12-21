package com.minimq.core.store;

import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.util.FileUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogQueueTest {

    @TempDir
    Path tempDir;

    private BrokerConfig config() {
        BrokerConfig config = new BrokerConfig();
        config.dataDir = tempDir.toString();
        config.flushMode = "ASYNC";
        config.maxSegmentBytes = 64 * 1024 * 1024;
        config.indexIntervalBytes = 4096;
        config.cleanupIntervalMs = 3_600_000;
        return config;
    }

    private byte[] payload(int size) {
        byte[] body = new byte[size];
        for (int i = 0; i < size; i++) {
            body[i] = (byte) ('a' + (i % 26));
        }
        return body;
    }

    @Test
    void shouldAppendAndReadInOrder() throws IOException {
        LogQueue queue = new LogQueue(tempDir.resolve("q"), "topic-a", 0, config());
        for (int i = 0; i < 100; i++) {
            assertEquals(i, queue.append(new Message("topic-a", "key-" + (i % 10), payload(32))));
        }
        assertEquals(100, queue.nextOffset());
        assertEquals(100, queue.messageCount());

        List<StoredMessage> all = queue.read(0, 1000, 1024 * 1024);
        assertEquals(100, all.size());
        for (int i = 0; i < 100; i++) {
            assertEquals(i, all.get(i).offset);
            assertEquals("key-" + (i % 10), all.get(i).key);
        }

        StoredMessage one = queue.readOne(57);
        assertEquals(57, one.offset);
        assertThrows(MiniMQException.class, () -> queue.readOne(1000));
        queue.close();
    }

    @Test
    void shouldRollSegmentsAndReadAcrossSegments() throws IOException {
        BrokerConfig config = config();
        config.maxSegmentBytes = 1024;
        config.indexIntervalBytes = 64;
        Path dir = tempDir.resolve("q-roll");
        LogQueue queue = new LogQueue(dir, "topic-b", 0, config);
        for (int i = 0; i < 80; i++) {
            queue.append(new Message("topic-b", "key-" + i, payload(80)));
        }
        assertTrue(FileUtils.listSegments(dir).size() > 1, "应该滚动出多个日志段");

        List<StoredMessage> all = queue.read(0, 1000, 10 * 1024 * 1024);
        assertEquals(80, all.size());
        for (int i = 0; i < 80; i++) {
            assertEquals(i, all.get(i).offset);
        }

        List<StoredMessage> middle = queue.read(35, 10, 1024 * 1024);
        assertEquals(10, middle.size());
        assertEquals(35, middle.get(0).offset);
        assertEquals(44, middle.get(9).offset);
        queue.close();
    }

    @Test
    void shouldSearchByKeyAndByTimestamp() throws Exception {
        LogQueue queue = new LogQueue(tempDir.resolve("q-search"), "topic-c", 0, config());
        queue.append(new Message("topic-c", "order-1", payload(16)));
        queue.append(new Message("topic-c", "order-2", payload(16)));
        queue.append(new Message("topic-c", "order-1", payload(16)));
        long timestamp = System.currentTimeMillis();
        Thread.sleep(10);
        queue.append(new Message("topic-c", "order-3", payload(16)));

        List<StoredMessage> byKey = queue.searchByKey("order-1", 10);
        assertEquals(2, byKey.size());
        assertEquals(0, byKey.get(0).offset);
        assertEquals(2, byKey.get(1).offset);

        List<StoredMessage> byTime = queue.readByTimestamp(timestamp, 10, 1024 * 1024);
        assertFalse(byTime.isEmpty());
        assertTrue(byTime.get(byTime.size() - 1).timestamp >= timestamp);
        queue.close();
    }

    @Test
    void shouldTruncateCorruptedTailOnRecovery() throws IOException {
        Path dir = tempDir.resolve("q-corrupt");
        LogQueue queue = new LogQueue(dir, "topic-d", 0, config());
        for (int i = 0; i < 5; i++) {
            queue.append(new Message("topic-d", "k", payload(20)));
        }
        queue.close();

        Path logFile = FileUtils.listSegments(dir).get(0);
        Files.write(logFile, new byte[16], StandardOpenOption.APPEND);

        LogQueue recovered = new LogQueue(dir, "topic-d", 0, config());
        assertEquals(5, recovered.nextOffset());
        assertEquals(5, recovered.read(0, 100, 1024 * 1024).size());
        recovered.close();
    }

    @Test
    void shouldDeleteExpiredSegments() throws IOException {
        BrokerConfig config = config();
        config.maxSegmentBytes = 1024;
        config.indexIntervalBytes = 64;
        Path dir = tempDir.resolve("q-clean");
        LogQueue queue = new LogQueue(dir, "topic-e", 0, config);
        for (int i = 0; i < 40; i++) {
            queue.append(new Message("topic-e", "k" + i, payload(60)));
        }
        int segmentsBefore = FileUtils.listSegments(dir).size();
        assertTrue(segmentsBefore > 1);

        int deleted = queue.cleanupExpired(-1L);
        assertTrue(deleted > 0);
        assertEquals(1, FileUtils.listSegments(dir).size());
        assertTrue(queue.firstOffset() > 0);
        queue.close();
    }
}
