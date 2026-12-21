package com.minimq.core.store;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;

import java.io.IOException;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 稀疏索引。
 * <p>
 * 每条索引 20 字节：offset(8) + 物理位置(4) + 时间戳(8)，用 <b>mmap</b> 映射到内存，
 * 查找时二分；内存占用 = 日志大小 / indexInterval * 20 字节，远小于全量索引。
 * <p>
 * 写入由上层 LogQueue 的队列锁串行化，读取也只在持队列锁时发生，因此这里不做额外并发控制。
 */
public class SparseIndex implements AutoCloseable {

    public static final int ENTRY_SIZE = 20;

    private final Path file;
    private final FileChannel channel;
    private final MappedByteBuffer mapped;
    private final int capacity;
    private int count;

    public SparseIndex(Path file, int capacity) throws IOException {
        this.file = file;
        this.capacity = Math.max(1024, capacity);
        Files.createDirectories(file.getParent());
        this.channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        this.mapped = channel.map(FileChannel.MapMode.READ_WRITE, 0, (long) this.capacity * ENTRY_SIZE);
    }

    /** 追加一条索引（由持锁的写入线程调用） */
    public void append(long offset, int position, long timestamp) {
        if (count >= capacity) {
            return; // 索引容量用尽：退化为从段首扫描，不影响正确性
        }
        int base = count * ENTRY_SIZE;
        mapped.putLong(base, offset);
        mapped.putInt(base + 8, position);
        mapped.putLong(base + 12, timestamp);
        count++;
    }

    /** 查找 offset <= targetOffset 的最后一条索引 */
    public IndexEntry findOffset(long targetOffset) {
        int idx = lastIndexWhereOffsetLessOrEqual(targetOffset);
        return idx < 0 ? null : readEntry(idx);
    }

    /** 查找 timestamp <= targetTimestamp 的最后一条索引 */
    public IndexEntry findTimestamp(long targetTimestamp) {
        int lo = 0;
        int hi = count - 1;
        int answer = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long ts = mapped.getLong(mid * ENTRY_SIZE + 12);
            if (ts <= targetTimestamp) {
                answer = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return answer < 0 ? null : readEntry(answer);
    }

    private int lastIndexWhereOffsetLessOrEqual(long targetOffset) {
        int lo = 0;
        int hi = count - 1;
        int answer = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long offset = mapped.getLong(mid * ENTRY_SIZE);
            if (offset <= targetOffset) {
                answer = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return answer;
    }

    private IndexEntry readEntry(int idx) {
        int base = idx * ENTRY_SIZE;
        return new IndexEntry(mapped.getLong(base), mapped.getInt(base + 8), mapped.getLong(base + 12));
    }

    public int count() {
        return count;
    }

    public int capacity() {
        return capacity;
    }

    /** 恢复时重建索引 */
    public void reset() {
        count = 0;
    }

    public void flush() {
        mapped.force();
    }

    public Path file() {
        return file;
    }

    @Override
    public void close() {
        try {
            mapped.force();
        } catch (Exception ignored) {
            // ignore
        }
        try {
            channel.close();
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.STORE_ERROR, "关闭索引文件失败: " + file, e);
        }
    }
}
