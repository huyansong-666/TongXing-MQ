package com.minimq.core.delivery;

import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 消费位点管理：group -> topic -> queue -> committedOffset。
 * <p>
 * 位点持久化到 append-only 的文本日志（key=offset），启动时回放。
 * 位点只在 ACK/NACK 后推进，保证至少一次投递。
 */
public class ConsumerOffsetManager implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ConsumerOffsetManager.class);
    private static final long COMPACT_THRESHOLD = 100_000;

    private final Path file;
    private final Map<String, Long> offsets = new ConcurrentHashMap<>();
    private final Object appendLock = new Object();
    private FileChannel channel;
    private long linesWritten;
    private volatile boolean closed;

    public ConsumerOffsetManager(Path dataDir) throws IOException {
        Files.createDirectories(dataDir);
        this.file = dataDir.resolve("consumer-offset.log");
        load();
        this.channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
    }

    private void load() throws IOException {
        if (!Files.exists(file)) {
            return;
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (String line : lines) {
            if (line == null || line.isBlank() || line.startsWith("#")) {
                continue;
            }
            int eq = line.lastIndexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq);
            try {
                offsets.put(key, Long.parseLong(line.substring(eq + 1).trim()));
            } catch (NumberFormatException ignored) {
                // skip corrupted line
            }
        }
        log.info("加载消费位点完成: file={}, keys={}", file, offsets.size());
    }

    public long getOffset(String group, String topic, int queueId) {
        return offsets.getOrDefault(key(group, topic, queueId), 0L);
    }

    /** 提交位点，只会前进不会回退 */
    public long commit(String group, String topic, int queueId, long offset) {
        String key = key(group, topic, queueId);
        long committed = offsets.merge(key, offset, Math::max);
        append(key, committed);
        return committed;
    }

    public Map<Integer, Long> offsetsOf(String group, String topic) {
        Map<Integer, Long> result = new LinkedHashMap<>();
        String prefix = group + "|" + topic + "|";
        offsets.forEach((key, value) -> {
            if (key.startsWith(prefix)) {
                try {
                    result.put(Integer.parseInt(key.substring(prefix.length())), value);
                } catch (NumberFormatException ignored) {
                    // ignore
                }
            }
        });
        return result;
    }

    public List<String> groups() {
        List<String> groups = new ArrayList<>();
        for (String key : offsets.keySet()) {
            int first = key.indexOf('|');
            if (first > 0) {
                String group = key.substring(0, first);
                if (!groups.contains(group)) {
                    groups.add(group);
                }
            }
        }
        return groups;
    }

    public void removeTopic(String topic) {
        offsets.keySet().removeIf(key -> {
            int first = key.indexOf('|');
            int second = key.indexOf('|', first + 1);
            return first > 0 && second > first && key.substring(first + 1, second).equals(topic);
        });
    }

    private void append(String key, long offset) {
        if (closed) {
            return;
        }
        byte[] line = (key + "=" + offset + "\n").getBytes(StandardCharsets.UTF_8);
        synchronized (appendLock) {
            try {
                channel.write(ByteBuffer.wrap(line));
                linesWritten++;
                if (linesWritten >= COMPACT_THRESHOLD) {
                    compact();
                }
            } catch (IOException e) {
                log.error("持久化消费位点失败: {}", key, e);
            }
        }
    }

    /** 位点日志压缩：重写为当前快照 */
    private void compact() throws IOException {
        channel.truncate(0);
        StringBuilder builder = new StringBuilder("# MiniMQ consumer offsets\n");
        offsets.forEach((key, value) -> builder.append(key).append('=').append(value).append('\n'));
        ByteBuffer buffer = ByteBuffer.wrap(builder.toString().getBytes(StandardCharsets.UTF_8));
        long position = 0;
        while (buffer.hasRemaining()) {
            position += channel.write(buffer, position);
        }
        channel.force(false);
        linesWritten = offsets.size();
        log.info("消费位点日志压缩完成: keys={}", offsets.size());
    }

    private String key(String group, String topic, int queueId) {
        if (group == null || group.isBlank()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "consumer group must not be blank");
        }
        return group + "|" + topic + "|" + queueId;
    }

    public void flush() {
        synchronized (appendLock) {
            try {
                channel.force(false);
            } catch (IOException e) {
                log.warn("刷盘消费位点失败", e);
            }
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        synchronized (appendLock) {
            try {
                channel.force(false);
                channel.close();
            } catch (IOException e) {
                log.warn("关闭消费位点文件失败", e);
            }
        }
    }
}
