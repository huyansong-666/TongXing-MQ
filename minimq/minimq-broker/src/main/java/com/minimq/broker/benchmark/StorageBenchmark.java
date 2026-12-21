package com.minimq.broker.benchmark;

import com.minimq.common.model.Message;
import com.minimq.common.model.StoredMessage;
import com.minimq.common.protocol.QueueInfo;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.store.MessageStore;
import com.minimq.core.store.TopicStore;
import com.minimq.core.util.FileUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * 存储引擎基准测试：对比同步刷盘 / 异步刷盘下的写入吞吐与延迟，以及顺序读性能。
 * <p>
 * 运行方式（项目根目录）：
 * <pre>
 * mvn -q -pl minimq-broker -am package -DskipTests
 * java -cp minimq-broker/target/minimq-broker-1.0.0.jar:/path/to/deps com.minimq.broker.benchmark.StorageBenchmark
 * # 或直接用 spring-boot 可执行 jar 的 PropertiesLauncher 指定 main class：
 * java -Dloader.main=com.minimq.broker.benchmark.StorageBenchmark -cp minimq-broker/target/minimq-broker-1.0.0.jar org.springframework.boot.loader.launch.PropertiesLauncher
 * </pre>
 */
public final class StorageBenchmark {

    private StorageBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        int asyncCount = args.length > 0 ? Integer.parseInt(args[0]) : 200_000;
        int syncCount = args.length > 1 ? Integer.parseInt(args[1]) : 2_000;
        int bodySize = args.length > 2 ? Integer.parseInt(args[2]) : 128;

        System.out.println("== MiniMQ Storage Benchmark ==");
        System.out.println("OS=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " / arch=" + System.getProperty("os.arch")
                + " / java=" + System.getProperty("java.version")
                + " / cpus=" + Runtime.getRuntime().availableProcessors());
        System.out.println("JVM maxHeap=" + (Runtime.getRuntime().maxMemory() / 1024 / 1024) + "MB");
        System.out.println();

        run("ASYNC", asyncCount, bodySize);
        run("SYNC", syncCount, bodySize);
    }

    private static void run(String mode, int count, int bodySize) throws Exception {
        Path dataDir = Path.of("./data/bench-" + mode.toLowerCase() + "-" + System.currentTimeMillis());
        BrokerConfig config = new BrokerConfig();
        config.dataDir = dataDir.toString();
        config.flushMode = mode;
        config.flushIntervalMs = 500;
        config.maxSegmentBytes = 256L * 1024 * 1024;
        config.indexIntervalBytes = 4096;
        config.cleanupIntervalMs = 3_600_000;
        config.autoCreateTopic = true;

        MessageStore store = new MessageStore(dataDir, config);
        store.init();
        TopicStore topic = store.createTopic("bench", 1, 1);
        byte[] body = new byte[bodySize];
        Arrays.fill(body, (byte) 'x');

        long[] latencies = new long[count];
        long writeStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            long t0 = System.nanoTime();
            topic.append(0, new Message("bench", "key-" + (i % 1000), body));
            latencies[i] = System.nanoTime() - t0;
        }
        long writeElapsed = System.nanoTime() - writeStart;
        long flushStart = System.nanoTime();
        store.flushAll();
        long flushMs = (System.nanoTime() - flushStart) / 1_000_000;

        Arrays.sort(latencies);
        double tps = count / (writeElapsed / 1e9);
        long p50 = latencies[count / 2] / 1_000;
        long p99 = latencies[Math.min(count - 1, (int) (count * 0.99))] / 1_000;
        long p999 = latencies[Math.min(count - 1, (int) (count * 0.999))] / 1_000;
        long max = latencies[count - 1] / 1_000;
        double avg = Arrays.stream(latencies).average().orElse(0) / 1_000.0;
        System.out.printf("[APPEND] flush=%-5s count=%d body=%dB tps=%.0f avg=%.2fus p50=%dus p99=%dus p99.9=%dus max=%dus flushAll=%dms%n",
                mode, count, bodySize, tps, avg, p50, p99, p999, max, flushMs);

        // 顺序读
        long readStart = System.nanoTime();
        long offset = 0;
        long total = 0;
        int batches = 0;
        long maxBatchNanos = 0;
        while (true) {
            long t0 = System.nanoTime();
            List<StoredMessage> batch = topic.read(0, offset, 512, 4L * 1024 * 1024);
            long cost = System.nanoTime() - t0;
            maxBatchNanos = Math.max(maxBatchNanos, cost);
            if (batch.isEmpty()) {
                break;
            }
            total += batch.size();
            offset = batch.get(batch.size() - 1).offset + 1;
            batches++;
        }
        long readElapsed = System.nanoTime() - readStart;
        double readTps = total / (readElapsed / 1e9);
        System.out.printf("[READ]   flush=%-5s count=%d batches=%d tps=%.0f avgBatch=%.2fus maxBatch=%dus%n",
                mode, total, batches, readTps,
                batches == 0 ? 0.0 : readElapsed / 1000.0 / batches, maxBatchNanos / 1_000);
        System.out.println();

        store.close();
        FileUtils.deleteRecursively(dataDir);
        System.out.println("[CLEAN] 已删除测试数据: " + dataDir);
    }
}
