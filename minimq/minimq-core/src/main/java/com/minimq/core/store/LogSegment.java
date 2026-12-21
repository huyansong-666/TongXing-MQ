package com.minimq.core.store;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 日志段：一个消息文件（.log）+ 一个稀疏索引文件（.index）。
 * <p>
 * 文件只追加、不随机改，删除以"段"为单位进行。
 */
public class LogSegment implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(LogSegment.class);
    private static final int HEAD_SIZE = 12;

    private final long baseOffset;
    private final Path logFile;
    private final FileChannel logChannel;
    private final SparseIndex index;
    private final long indexIntervalBytes;

    private long wrotePosition;
    private long lastOffset = -1;
    private long messageCount;
    private long maxTimestamp;
    private long lastModifiedMs;
    private long lastIndexedPosition = -1;
    private boolean closed;

    public LogSegment(Path dir, long baseOffset, long maxSegmentBytes, int indexIntervalBytes) throws IOException {
        this.baseOffset = baseOffset;
        this.indexIntervalBytes = Math.max(1, indexIntervalBytes);
        Files.createDirectories(dir);
        this.logFile = dir.resolve(String.format("%020d.log", baseOffset));
        this.logChannel = FileChannel.open(logFile, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        int capacity = (int) Math.min(Integer.MAX_VALUE,
                Math.max(1024, maxSegmentBytes / this.indexIntervalBytes + 1024));
        this.index = new SparseIndex(dir.resolve(String.format("%020d.index", baseOffset)), capacity);
        this.wrotePosition = logChannel.size();
        this.lastModifiedMs = System.currentTimeMillis();
    }

    /**
     * 追加一条消息。调用方（LogQueue）负责加锁。
     */
    public void append(MessageRecord record) {
        if (closed) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "segment closed: " + baseOffset);
        }
        if (lastOffset >= 0 && record.offset != lastOffset + 1) {
            throw new MiniMQException(ErrorCode.STORE_ERROR,
                    "offset not continuous, expected=" + (lastOffset + 1) + ", actual=" + record.offset);
        }
        if (lastOffset < 0 && record.offset != baseOffset) {
            throw new MiniMQException(ErrorCode.STORE_ERROR,
                    "first offset mismatch, baseOffset=" + baseOffset + ", actual=" + record.offset);
        }
        ByteBuffer buffer = RecordCodec.encode(record);
        long start = wrotePosition;
        writeFully(buffer, start);
        wrotePosition = start + record.size;

        if (lastIndexedPosition < 0 || start - lastIndexedPosition >= indexIntervalBytes) {
            index.append(record.offset, (int) start, record.timestamp);
            lastIndexedPosition = start;
        }
        lastOffset = record.offset;
        messageCount++;
        maxTimestamp = Math.max(maxTimestamp, record.timestamp);
        lastModifiedMs = System.currentTimeMillis();
    }

    /**
     * 从 startOffset 起顺序读取，最多 maxCount 条 / maxBytes 字节。
     */
    public List<MessageRecord> read(long startOffset, int maxCount, long maxBytes) {
        if (maxCount <= 0) {
            return List.of();
        }
        List<MessageRecord> records = new ArrayList<>();
        if (lastOffset < 0 || startOffset > lastOffset || startOffset < baseOffset) {
            return records;
        }
        IndexEntry entry = index.findOffset(startOffset);
        long position = entry == null ? 0 : entry.position;
        long bytes = 0;
        while (position < wrotePosition && records.size() < maxCount) {
            MessageRecord record = readRecordAt(position);
            if (record == null) {
                break;
            }
            position += record.size;
            bytes += record.size;
            if (record.offset < startOffset) {
                continue;
            }
            records.add(record);
            if (bytes >= maxBytes) {
                break;
            }
        }
        return records;
    }

    /**
     * 从 timestamp 起顺序读取（用于按时间检索消息）。
     */
    public List<MessageRecord> readByTimestamp(long timestamp, int maxCount, long maxBytes) {
        if (maxCount <= 0 || lastOffset < 0) {
            return List.of();
        }
        List<MessageRecord> records = new ArrayList<>();
        IndexEntry entry = index.findTimestamp(timestamp);
        long position = entry == null ? 0 : entry.position;
        long bytes = 0;
        while (position < wrotePosition && records.size() < maxCount) {
            MessageRecord record = readRecordAt(position);
            if (record == null) {
                break;
            }
            position += record.size;
            bytes += record.size;
            if (record.timestamp < timestamp) {
                continue;
            }
            records.add(record);
            if (bytes >= maxBytes) {
                break;
            }
        }
        return records;
    }

    /**
     * 启动恢复：扫描文件重建 offset / 索引 / 统计信息；尾部残缺或 CRC 损坏的数据直接截断。
     */
    public RecoveryResult recover() {
        long validBytes = 0;
        long lastOff = -1;
        long count = 0;
        long maxTs = 0;
        try {
            index.reset();
            lastIndexedPosition = -1;
            long fileSize = logChannel.size();
            long position = 0;
            while (position + HEAD_SIZE <= fileSize) {
                ByteBuffer head = ByteBuffer.allocate(HEAD_SIZE);
                if (!readFully(head, position)) {
                    break;
                }
                head.flip();
                int totalSize = head.getInt();
                int magic = head.getInt();
                if (magic != RecordCodec.MAGIC || totalSize < RecordCodec.FIXED_HEADER_SIZE
                        || totalSize > RecordCodec.MAX_RECORD_BYTES) {
                    break;
                }
                ByteBuffer full = ByteBuffer.allocate(totalSize);
                if (!readFully(full, position)) {
                    break;
                }
                full.flip();
                MessageRecord record;
                try {
                    record = RecordCodec.decode(full);
                } catch (Exception e) {
                    log.warn("恢复时发现损坏消息，截断尾部: segment={}, position={}, reason={}",
                            logFile.getFileName(), position, e.getMessage());
                    break;
                }
                if (lastOff >= 0 && record.offset != lastOff + 1) {
                    log.warn("恢复时发现 offset 不连续，截断尾部: segment={}, expected={}, actual={}",
                            logFile.getFileName(), lastOff + 1, record.offset);
                    break;
                }
                if (lastIndexedPosition < 0 || position - lastIndexedPosition >= indexIntervalBytes) {
                    index.append(record.offset, (int) position, record.timestamp);
                    lastIndexedPosition = position;
                }
                lastOff = record.offset;
                maxTs = Math.max(maxTs, record.timestamp);
                count++;
                position += totalSize;
                validBytes = position;
            }
            if (validBytes < fileSize) {
                logChannel.truncate(validBytes);
                logChannel.force(true);
            }
            this.wrotePosition = validBytes;
            this.lastOffset = lastOff;
            this.messageCount = count;
            this.maxTimestamp = maxTs;
            this.lastModifiedMs = System.currentTimeMillis();
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "恢复日志段失败: " + logFile, e);
        }
        RecoveryResult result = new RecoveryResult();
        result.messageCount = count;
        result.lastOffset = lastOff;
        result.maxTimestamp = maxTs;
        result.validBytes = validBytes;
        return result;
    }

    public void flush() {
        if (closed) {
            return;
        }
        try {
            logChannel.force(false);
            index.flush();
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "刷盘失败: " + logFile, e);
        }
    }

    public boolean isFull(long maxSegmentBytes) {
        return wrotePosition >= maxSegmentBytes;
    }

    public long baseOffset() {
        return baseOffset;
    }

    public long lastOffset() {
        return lastOffset;
    }

    public long wrotePosition() {
        return wrotePosition;
    }

    public long messageCount() {
        return messageCount;
    }

    public long maxTimestamp() {
        return maxTimestamp;
    }

    public long lastModifiedMs() {
        return lastModifiedMs;
    }

    public Path logFile() {
        return logFile;
    }

    private MessageRecord readRecordAt(long position) {
        ByteBuffer head = ByteBuffer.allocate(HEAD_SIZE);
        if (!readFully(head, position)) {
            return null;
        }
        head.flip();
        int totalSize = head.getInt();
        int magic = head.getInt();
        if (magic != RecordCodec.MAGIC || totalSize < RecordCodec.FIXED_HEADER_SIZE
                || totalSize > RecordCodec.MAX_RECORD_BYTES) {
            return null;
        }
        ByteBuffer full = ByteBuffer.allocate(totalSize);
        if (!readFully(full, position)) {
            return null;
        }
        full.flip();
        return RecordCodec.decode(full);
    }

    private boolean readFully(ByteBuffer buffer, long position) {
        try {
            long current = position;
            while (buffer.hasRemaining()) {
                int read = logChannel.read(buffer, current);
                if (read < 0) {
                    return false;
                }
                current += read;
            }
            return true;
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "读取日志失败: " + logFile, e);
        }
    }

    private void writeFully(ByteBuffer buffer, long position) {
        try {
            long current = position;
            while (buffer.hasRemaining()) {
                current += logChannel.write(buffer, current);
            }
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "写入日志失败: " + logFile, e);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            logChannel.force(false);
        } catch (IOException ignored) {
            // ignore
        }
        try {
            logChannel.close();
        } catch (IOException e) {
            log.warn("关闭日志文件失败: {}", logFile, e);
        }
        index.close();
    }

    public void delete() {
        close();
        try {
            Files.deleteIfExists(logFile);
            Files.deleteIfExists(index.file());
        } catch (IOException e) {
            log.warn("删除日志段失败: {}", logFile, e);
        }
    }

    public static class RecoveryResult {
        public long messageCount;
        public long lastOffset;
        public long maxTimestamp;
        public long validBytes;
    }
}
