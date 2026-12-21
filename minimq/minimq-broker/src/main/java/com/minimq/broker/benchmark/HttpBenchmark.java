package com.minimq.broker.benchmark;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 端到端 HTTP 压测：并发生成消息 + 顺序拉取消费，统计 TPS / 延迟分位数。
 * <p>
 * 用法：先启动 Broker，然后执行：
 * <pre>
 * java -Dloader.main=com.minimq.broker.benchmark.HttpBenchmark -cp minimq-broker/target/minimq-broker-1.0.0.jar org.springframework.boot.loader.launch.PropertiesLauncher http://127.0.0.1:18700 20000 8
 * </pre>
 */
public final class HttpBenchmark {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private HttpBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        String baseUrl = args.length > 0 ? args[0] : "http://127.0.0.1:18700";
        int count = args.length > 1 ? Integer.parseInt(args[1]) : 20_000;
        int concurrency = args.length > 2 ? Integer.parseInt(args[2]) : 8;
        String topic = "bench-http-" + (System.currentTimeMillis() % 1_000_000);
        int queueCount = 8;

        System.out.println("== MiniMQ End-to-End HTTP Benchmark ==");
        System.out.println("OS=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " / java=" + System.getProperty("java.version")
                + " / cpus=" + Runtime.getRuntime().availableProcessors());
        System.out.println("broker=" + baseUrl + " count=" + count + " concurrency=" + concurrency);
        System.out.println();

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        ensureTopic(client, baseUrl, topic, queueCount);

        byte[] payload = new byte[128];
        Arrays.fill(payload, (byte) 'x');
        String bodyBase64 = Base64.getEncoder().encodeToString(payload);

        int perWorker = Math.max(1, count / concurrency);
        count = perWorker * concurrency;
        long[][] latencies = new long[concurrency][perWorker];
        AtomicInteger errors = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        long start = System.nanoTime();
        for (int worker = 0; worker < concurrency; worker++) {
            final int workerIndex = worker;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    for (int i = 0; i < perWorker; i++) {
                        long t0 = System.nanoTime();
                        boolean ok = doProduce(client, baseUrl, topic, bodyBase64, i);
                        latencies[workerIndex][i] = System.nanoTime() - t0;
                        if (!ok) {
                            errors.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
        }
        ready.await();
        go.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        long elapsed = System.nanoTime() - start;
        pool.shutdown();

        long[] all = new long[count];
        int idx = 0;
        for (long[] row : latencies) {
            for (long value : row) {
                all[idx++] = value;
            }
        }
        Arrays.sort(all);
        double tps = count / (elapsed / 1e9);
        System.out.printf("[PRODUCE] count=%d concurrency=%d tps=%.0f avg=%.2fms p50=%.2fms p99=%.2fms p99.9=%.2fms errors=%d%n",
                count, concurrency, tps,
                Arrays.stream(all).average().orElse(0) / 1e6,
                all[all.length / 2] / 1e6,
                all[(int) (all.length * 0.99)] / 1e6,
                all[(int) (all.length * 0.999)] / 1e6,
                errors.get());

        if (errors.get() > 0) {
            System.out.println("[WARN] 存在失败请求，压测结果仅供参考");
        }

        // 消费：轮转每个队列顺序拉取，按批 ACK 推进位点；全部消费完立即停止计时
        String group = "bench-group-" + System.currentTimeMillis();
        long expected = count;
        long pulled = 0;
        long consumeStart = System.nanoTime();
        int emptyRounds = 0;
        while (pulled < expected && emptyRounds < 20) {
            boolean any = false;
            for (int queueId = 0; queueId < queueCount; queueId++) {
                PullResult result = doPull(client, baseUrl, group, topic, queueId);
                if (result.count == 0) {
                    continue;
                }
                any = true;
                pulled += result.count;
                doAck(client, baseUrl, group, topic, queueId, result.lastOffset);
            }
            if (!any) {
                emptyRounds++;
                Thread.sleep(50);
            } else {
                emptyRounds = 0;
            }
        }
        long consumeElapsed = System.nanoTime() - consumeStart;
        double consumeTps = pulled / (consumeElapsed / 1e9);
        System.out.printf("[CONSUME] group=%s pulled=%d expected=%d tps=%.0f elapsed=%dms emptyRounds=%d%n",
                group, pulled, expected, consumeTps, consumeElapsed / 1_000_000, emptyRounds);
    }

    private static void ensureTopic(HttpClient client, String baseUrl, String topic, int queueCount) throws Exception {
        String body = "{\"topic\":\"" + topic + "\",\"queueCount\":" + queueCount + ",\"retentionHours\":24}";
        HttpResponse<String> response = client.send(postJson(baseUrl + "/api/v1/topics", body),
                HttpResponse.BodyHandlers.ofString());
        System.out.println("[TOPIC] create " + topic + " -> " + response.body());
    }

    private static boolean doProduce(HttpClient client, String baseUrl, String topic, String bodyBase64, int seq) {
        String body = "{\"topic\":\"" + topic + "\",\"queueId\":-1,\"key\":\"bench-key-" + (seq % 1000)
                + "\",\"bodyBase64\":\"" + bodyBase64 + "\",\"delayMs\":0}";
        try {
            HttpResponse<String> response = client.send(postJson(baseUrl + "/api/v1/produce", body),
                    HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 && response.body().contains("\"code\":0");
        } catch (Exception e) {
            return false;
        }
    }

    private static PullResult doPull(HttpClient client, String baseUrl, String group, String topic, int queueId)
            throws Exception {
        String body = "{\"group\":\"" + group + "\",\"topic\":\"" + topic + "\",\"queueId\":" + queueId
                + ",\"maxMessages\":512,\"maxWaitMs\":100}";
        HttpResponse<String> response = client.send(postJson(baseUrl + "/api/v1/pull", body),
                HttpResponse.BodyHandlers.ofString());
        JsonNode root = MAPPER.readTree(response.body());
        JsonNode messages = root.path("data").path("messages");
        PullResult result = new PullResult();
        result.count = messages.size();
        if (result.count > 0) {
            result.lastOffset = messages.get(result.count - 1).path("offset").asLong();
        }
        return result;
    }

    private static void doAck(HttpClient client, String baseUrl, String group, String topic, int queueId,
                              long offset) throws Exception {
        String body = "{\"group\":\"" + group + "\",\"topic\":\"" + topic + "\",\"queueId\":" + queueId
                + ",\"offset\":" + offset + "}";
        client.send(postJson(baseUrl + "/api/v1/ack", body), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest postJson(String url, String body) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }

    private static final class PullResult {
        int count;
        long lastOffset;
    }
}
