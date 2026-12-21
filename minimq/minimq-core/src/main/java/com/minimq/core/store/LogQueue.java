package com.minimq.core.store;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.common.protocol.QueueInfo;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.util.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 单个队列（分区）：由多个 {@link LogSegment} 顺序组成。
 * <p>
 * 所有读写都在队列锁内完成：写入是纯追加，读取按稀疏索引定位后顺序扫描。
 * 这样实现的代价是读写互斥，好处是逻辑简单、可见性安全（适合单机学习版）。
 */
public class LogQueue implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LogQueue.class);

    private final String topic;
    private final int queueId;
    private final Path dir;
    private final BrokerConfig config;
    private final Object lock = new Object();
    private final List<LogSegment> segments = new ArrayList<>();
    private final KeyIndex keyIndex = new KeyIndex();

    private long nextOffset;
    private long firstOffset;
    private long messageCount;
    private long sizeBytes;
    private boolean closed;

    public LogQueue(Path dir, String topic, int queueId, BrokerConfig config) throws IOException {
        this.dir = dir;
        this.topic = topic;
        this.queueId = queueId;
        this.config = config;
        Files.createDirectories(dir);
        loadSegments();
    }

    private void loadSegments() throws IOException {
        List<Path> logFiles = FileUtils.listSegments(dir);
        for (Path logFile : logFiles) {
            long baseOffset = FileUtils.parseBaseOffset(logFile);
            LogSegment segment = new LogSegment(dir, baseOffset, config.maxSegmentBytes, config.indexIntervalBytes);
            LogSegment.RecoveryResult result = segment.recover();
            segments.add(segment);
            log.info("恢复日志段: topic={}, queue={}, segment={}, messages={}, lastOffset={}",
                    topic, queueId, logFile.getFileName(), result.messageCount, result.lastOffset);
        }
        if (segments.isEmpty()) {
            segments.add(new LogSegment(dir, 0, config.maxSegmentBytes, config.indexIntervalBytes));
        }
        long messageTotal = 0;
        long size = 0;
        long next = 0;
        long first = segments.get(0).baseOffset();
        for (LogSegment segment : segments) {
            messageTotal += segment.messageCount();
            size += segment.wrotePosition();
            if (segment.lastOffset() >= 0) {
                next = Math.max(next, segment.lastOffset() + 1);
            } else {
                next = Math.max(next, segment.baseOffset());
            }
        }
        this.messageCount = messageTotal;
        this.sizeBytes = size;
        this.nextOffset = next;
        this.firstOffset = first;
        rebuildKeyIndex();
        LogSegment active = segments.get(segments.size() - 1);
        if (active.isFull(config.maxSegmentBytes) && active.lastOffset() >= 0) {
            segments.add(new LogSegment(dir, nextOffset, config.maxSegmentBytes, config.indexIntervalBytes));
            log.info("队列末尾日志段已满，创建新段: topic={}, queue={}, baseOffset={}", topic, queueId, nextOffset);
        }
    }

    private void rebuildKeyIndex() {
        keyIndex.clear();
        long offset = firstOffset;
        while (offset < nextOffset) {
            List<StoredMessage> batch = read(offset, 1000, 64L * 1024 * 1024);
            if (batch.isEmpty()) {
                break;
            }
            for (StoredMessage message : batch) {
                keyIndex.add(message.key, message.offset);
                offset = message.offset + 1;
            }
        }
    }

    /** 追加一条消息，返回分配的 offset。 */
    public long append(Message message) {
        synchronized (lock) {
            ensureOpen();
            MessageRecord record = new MessageRecord(nextOffset, System.currentTimeMillis(),
                    message.retryCount, message.key, message.body);
            LogSegment active = segments.get(segments.size() - 1);
            if (active.isFull(config.maxSegmentBytes) && active.lastOffset() >= 0) {
                active.flush();
                try {
                    active = new LogSegment(dir, nextOffset, config.maxSegmentBytes, config.indexIntervalBytes);
                } catch (IOException e) {
                    throw new MiniMQException(ErrorCode.STORE_ERROR,
                            "创建新日志段失败: topic=" + topic + ", queue=" + queueId, e);
                }
                segments.add(active);
            }
            active.append(record);
            keyIndex.add(record.key, record.offset);
            nextOffset++;
            messageCount++;
            sizeBytes += record.size;
            if (config.syncFlush()) {
                active.flush();
            }
            return record.offset;
        }
    }

    public List<StoredMessage> read(long startOffset, int maxCount, long maxBytes) {
        synchronized (lock) {
            ensureOpen();
            if (maxCount <= 0) {
                return List.of();
            }
            long offset = Math.max(startOffset, firstOffset);
            if (offset >= nextOffset) {
                return List.of();
            }
            List<StoredMessage> result = new ArrayList<>();
            long bytes = 0;
            for (LogSegment segment : segments) {
                if (segment.lastOffset() < offset) {
                    continue;
                }
                int remaining = maxCount - result.size();
                if (remaining <= 0 || bytes >= maxBytes) {
                    break;
                }
                List<MessageRecord> records = segment.read(offset, remaining, maxBytes - bytes);
                for (MessageRecord record : records) {
                    result.add(toStored(record));
                    bytes += record.size;
                    offset = record.offset + 1;
                }
            }
            return result;
        }
    }

    public StoredMessage readOne(long offset) {
        synchronized (lock) {
            StoredMessage message = readFromSegments(offset);
            if (message == null) {
                throw new MiniMQException(ErrorCode.MESSAGE_NOT_FOUND,
                        "message not found: topic=" + topic + ", queue=" + queueId + ", offset=" + offset);
            }
            return message;
        }
    }

    private StoredMessage readFromSegments(long offset) {
        for (LogSegment segment : segments) {
            if (offset < segment.baseOffset() || segment.lastOffset() < offset) {
                continue;
            }
            List<MessageRecord> records = segment.read(offset, 1, 64L * 1024 * 1024);
            if (!records.isEmpty() && records.get(0).offset == offset) {
                return toStored(records.get(0));
            }
        }
        return null;
    }

    public List<StoredMessage> readByTimestamp(long timestamp, int maxCount, long maxBytes) {
        synchronized (lock) {
            List<StoredMessage> result = new ArrayList<>();
            long bytes = 0;
            for (LogSegment segment : segments) {
                if (maxCount - result.size() <= 0 || bytes >= maxBytes) {
                    break;
                }
                List<MessageRecord> records = segment.readByTimestamp(timestamp,
                        maxCount - result.size(), maxBytes - bytes);
                for (MessageRecord record : records) {
                    result.add(toStored(record));
                    bytes += record.size;
                }
            }
            return result;
        }
    }

    public List<StoredMessage> searchByKey(String key, int limit) {
        List<Long> offsets = keyIndex.lookup(key);
        if (offsets.isEmpty()) {
            return List.of();
        }
        synchronized (lock) {
            List<StoredMessage> result = new ArrayList<>();
            for (long offset : offsets) {
                if (result.size() >= limit) {
                    break;
                }
                StoredMessage message = readFromSegments(offset);
                if (message != null) {
                    result.add(message);
                }
            }
            return result;
        }
    }

    /** 按保留时长清理最老的日志段（不删当前活跃段） */
    public int cleanupExpired(long retentionMs) {
        synchronized (lock) {
            int deleted = 0;
            long now = System.currentTimeMillis();
            while (segments.size() > 1) {
                LogSegment head = segments.get(0);
                if (head.lastModifiedMs() >= now - retentionMs) {
                    break;
                }
                sizeBytes -= head.wrotePosition();
                messageCount -= head.messageCount();
                head.delete();
                segments.remove(0);
                firstOffset = segments.get(0).baseOffset();
                deleted++;
                log.info("清理过期日志段: topic={}, queue={}, newFirstOffset={}", topic, queueId, firstOffset);
            }
            return deleted;
        }
    }

    public void flush() {
        synchronized (lock) {
            for (LogSegment segment : segments) {
                segment.flush();
            }
        }
    }

    public QueueInfo queueInfo() {
        synchronized (lock) {
            return new QueueInfo(queueId, firstOffset, nextOffset, messageCount, sizeBytes);
        }
    }

    public long nextOffset() {
        synchronized (lock) {
            return nextOffset;
        }
    }

    public long firstOffset() {
        synchronized (lock) {
            return firstOffset;
        }
    }

    public long messageCount() {
        synchronized (lock) {
            return messageCount;
        }
    }

    public String topic() {
        return topic;
    }

    public int queueId() {
        return queueId;
    }

    private StoredMessage toStored(MessageRecord record) {
        return new StoredMessage(topic, queueId, record.offset, record.timestamp, record.retryCount,
                record.key, record.body);
    }

    private void ensureOpen() {
        if (closed) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "queue closed: " + topic + "-" + queueId);
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            for (LogSegment segment : segments) {
                segment.close();
            }
        }
    }

    public void deleteAll() {
        close();
        try {
            FileUtils.deleteRecursively(dir);
        } catch (IOException e) {
            log.warn("删除队列目录失败: {}", dir, e);
        }
    }
}
