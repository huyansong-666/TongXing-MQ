package com.minimq.core.store;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.common.model.TopicConfig;
import com.minimq.common.protocol.QueueInfo;
import com.minimq.common.protocol.TopicInfo;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.util.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * 一个 Topic 的存储：N 个队列 + topic.properties 元数据。
 * 目录结构：
 * <pre>
 * {dataDir}/topics/{topic}/topic.properties
 * {dataDir}/topics/{topic}/q-0/00000000000000000000.log / .index
 * </pre>
 */
public class TopicStore implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TopicStore.class);
    private static final String CONFIG_FILE = "topic.properties";

    private final Path dir;
    private final TopicConfig config;
    private final BrokerConfig brokerConfig;
    private final Map<Integer, LogQueue> queues = new TreeMap<>();

    private TopicStore(Path dir, TopicConfig config, BrokerConfig brokerConfig) throws IOException {
        this.dir = dir;
        this.config = config;
        this.brokerConfig = brokerConfig;
        Files.createDirectories(dir);
        writeConfigIfAbsent();
        for (int i = 0; i < config.queueCount; i++) {
            queues.put(i, new LogQueue(dir.resolve("q-" + i), config.topic, i, brokerConfig));
        }
        log.info("Topic 加载完成: topic={}, queues={}", config.topic, config.queueCount);
    }

    public static TopicStore create(Path topicsDir, String topic, int queueCount, int retentionHours,
                                    BrokerConfig brokerConfig) throws IOException {
        Path dir = topicsDir.resolve(topic);
        Files.createDirectories(dir);
        TopicConfig config = new TopicConfig(topic, queueCount, retentionHours);
        TopicStore store = new TopicStore(dir, config, brokerConfig);
        store.saveConfig();
        return store;
    }

    public static TopicStore load(Path topicDir, BrokerConfig brokerConfig) throws IOException {
        String topicName = topicDir.getFileName().toString();
        int queueCount = brokerConfig.defaultQueueCount;
        int retentionHours = brokerConfig.defaultRetentionHours;
        Path configFile = topicDir.resolve(CONFIG_FILE);
        if (Files.exists(configFile)) {
            Properties properties = new Properties();
            try (InputStream in = Files.newInputStream(configFile)) {
                properties.load(in);
            }
            queueCount = parseInt(properties.getProperty("queueCount"), queueCount);
            retentionHours = parseInt(properties.getProperty("retentionHours"), retentionHours);
        }
        TopicConfig config = new TopicConfig(topicName, Math.max(1, queueCount), Math.max(1, retentionHours));
        return new TopicStore(topicDir, config, brokerConfig);
    }

    private static int parseInt(String value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private void writeConfigIfAbsent() throws IOException {
        Path configFile = dir.resolve(CONFIG_FILE);
        if (!Files.exists(configFile)) {
            saveConfig();
        }
    }

    private void saveConfig() throws IOException {
        Properties properties = new Properties();
        properties.setProperty("topic", config.topic);
        properties.setProperty("queueCount", String.valueOf(config.queueCount));
        properties.setProperty("retentionHours", String.valueOf(config.retentionHours));
        try (OutputStream out = Files.newOutputStream(dir.resolve(CONFIG_FILE))) {
            properties.store(out, "MiniMQ topic config");
        }
    }

    public long append(int queueId, Message message) {
        return queue(queueId).append(message);
    }

    public List<StoredMessage> read(int queueId, long startOffset, int maxCount, long maxBytes) {
        return queue(queueId).read(startOffset, maxCount, maxBytes);
    }

    public StoredMessage readOne(int queueId, long offset) {
        return queue(queueId).readOne(offset);
    }

    public List<StoredMessage> readByTimestamp(int queueId, long timestamp, int maxCount, long maxBytes) {
        return queue(queueId).readByTimestamp(timestamp, maxCount, maxBytes);
    }

    public List<StoredMessage> searchByKey(int queueId, String key, int limit) {
        return queue(queueId).searchByKey(key, limit);
    }

    public LogQueue queue(int queueId) {
        LogQueue queue = queues.get(queueId);
        if (queue == null) {
            throw new MiniMQException(ErrorCode.QUEUE_NOT_FOUND,
                    "queue not found: topic=" + config.topic + ", queueId=" + queueId);
        }
        return queue;
    }

    public TopicInfo topicInfo() {
        TopicInfo info = new TopicInfo();
        info.topic = config.topic;
        info.queueCount = config.queueCount;
        info.retentionHours = config.retentionHours;
        List<QueueInfo> queueInfos = new ArrayList<>();
        for (LogQueue queue : queues.values()) {
            queueInfos.add(queue.queueInfo());
        }
        info.queues = queueInfos;
        return info;
    }

    public QueueInfo queueInfo(int queueId) {
        return queue(queueId).queueInfo();
    }

    public int cleanupExpired() {
        int deleted = 0;
        long retentionMs = config.retentionHours * 3600_000L;
        for (LogQueue queue : queues.values()) {
            deleted += queue.cleanupExpired(retentionMs);
        }
        return deleted;
    }

    public void flush() {
        for (LogQueue queue : queues.values()) {
            queue.flush();
        }
    }

    public String topic() {
        return config.topic;
    }

    public int queueCount() {
        return config.queueCount;
    }

    public int retentionHours() {
        return config.retentionHours;
    }

    public Path dir() {
        return dir;
    }

    @Override
    public void close() {
        for (LogQueue queue : queues.values()) {
            queue.close();
        }
    }

    public void deleteAll() {
        close();
        try {
            FileUtils.deleteRecursively(dir);
        } catch (IOException e) {
            log.warn("删除 Topic 目录失败: {}", dir, e);
        }
    }
}
