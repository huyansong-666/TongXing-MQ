package com.minimq.core.store;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.protocol.TopicInfo;
import com.minimq.core.config.BrokerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * 存储层入口：管理所有 Topic，负责启动加载、自动建 Topic、过期清理。
 */
public class MessageStore implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MessageStore.class);

    private final Path root;
    private final BrokerConfig config;
    private final Map<String, TopicStore> topics = new ConcurrentHashMap<>();
    private final ScheduledExecutorService cleaner =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "minimq-store-cleaner");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean started;

    public MessageStore(Path root, BrokerConfig config) {
        this.root = root;
        this.config = config;
    }

    /** 扫描数据目录，加载所有 Topic 并恢复日志 */
    public synchronized void init() throws IOException {
        if (started) {
            return;
        }
        Files.createDirectories(root);
        Path topicsDir = root.resolve("topics");
        Files.createDirectories(topicsDir);
        try (Stream<Path> stream = Files.list(topicsDir)) {
            List<Path> dirs = stream.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
            for (Path dir : dirs) {
                try {
                    TopicStore store = TopicStore.load(dir, config);
                    topics.put(store.topic(), store);
                } catch (Exception e) {
                    log.error("加载 Topic 失败，跳过: {}", dir, e);
                }
            }
        }
        started = true;
        cleaner.scheduleWithFixedDelay(this::cleanupExpired, config.cleanupIntervalMs,
                config.cleanupIntervalMs, TimeUnit.MILLISECONDS);
        log.info("MessageStore 初始化完成: dataDir={}, topics={}", root.toAbsolutePath(), topics.keySet());
    }

    public TopicStore getOrCreateTopic(String topic) {
        TopicStore store = topics.get(topic);
        if (store != null) {
            return store;
        }
        synchronized (this) {
            store = topics.get(topic);
            if (store != null) {
                return store;
            }
            try {
                TopicStore created = TopicStore.create(root.resolve("topics"), topic,
                        config.defaultQueueCount, config.defaultRetentionHours, config);
                topics.put(topic, created);
                log.info("自动创建 Topic: {}, queueCount={}", topic, config.defaultQueueCount);
                return created;
            } catch (IOException e) {
                throw new MiniMQException(ErrorCode.STORE_ERROR, "创建 Topic 失败: " + topic, e);
            }
        }
    }

    public synchronized TopicStore createTopic(String topic, int queueCount, int retentionHours) {
        if (topics.containsKey(topic)) {
            throw new MiniMQException(ErrorCode.TOPIC_ALREADY_EXISTS, "topic already exists: " + topic);
        }
        try {
            TopicStore store = TopicStore.create(root.resolve("topics"), topic, queueCount, retentionHours, config);
            topics.put(topic, store);
            log.info("创建 Topic: {}, queueCount={}, retentionHours={}", topic, queueCount, retentionHours);
            return store;
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "创建 Topic 失败: " + topic, e);
        }
    }

    public TopicStore getTopic(String topic) {
        TopicStore store = topics.get(topic);
        if (store == null) {
            throw new MiniMQException(ErrorCode.TOPIC_NOT_FOUND, "topic not found: " + topic);
        }
        return store;
    }

    public boolean exists(String topic) {
        return topics.containsKey(topic);
    }

    public List<TopicInfo> listTopics() {
        List<String> names = new ArrayList<>(topics.keySet());
        names.sort(Comparator.naturalOrder());
        List<TopicInfo> result = new ArrayList<>(names.size());
        for (String name : names) {
            result.add(topics.get(name).topicInfo());
        }
        return result;
    }

    public synchronized void deleteTopic(String topic) {
        TopicStore store = topics.remove(topic);
        if (store == null) {
            throw new MiniMQException(ErrorCode.TOPIC_NOT_FOUND, "topic not found: " + topic);
        }
        store.deleteAll();
        log.info("删除 Topic: {}", topic);
    }

    private void cleanupExpired() {
        try {
            AtomicInteger deleted = new AtomicInteger();
            topics.values().forEach(store -> {
                try {
                    deleted.addAndGet(store.cleanupExpired());
                } catch (Exception e) {
                    log.warn("清理 Topic 过期数据失败: {}", store.topic(), e);
                }
            });
            if (deleted.get() > 0) {
                log.info("过期数据清理完成，删除日志段数量: {}", deleted.get());
            }
        } catch (Exception e) {
            log.error("过期数据清理任务异常", e);
        }
    }

    public void flushAll() {
        topics.values().forEach(TopicStore::flush);
    }

    public Path root() {
        return root;
    }

    public int topicCount() {
        return topics.size();
    }

    @Override
    public void close() {
        cleaner.shutdownNow();
        topics.values().forEach(TopicStore::close);
    }
}
