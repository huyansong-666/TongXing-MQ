package com.minimq.broker.benchmark;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 端到端消费延迟压测：客户端 A 发消息（消息体写入发送时间戳），客户端 B 长轮询消费，
 * 统计"发送 -> 消费到"的端到端延迟分布。
 */
public final class E2eLatencyBenchmark {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private E2eLatencyBenchmark() {
    }

    public static void main(String[] args) throws Exception {
        String baseUrl = args.length > 0 ? args[0] : "http://127.0.0.1:18700";
        int count = args.length > 1 ? Integer.parseInt(args[1]) : 500;
        String topic = "bench-latency-" + (System.currentTimeMillis() % 1_000_000);
        String group = "bench-latency-group-" + System.currentTimeMillis();

        System.out.println("== MiniMQ End-to-End Latency Benchmark ==");
        System.out.println("broker=" + baseUrl + " count=" + count + " topic=" + topic);

        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        createTopic(client, baseUrl, topic);

        long nanoBase = System.nanoTime();
        long[] latencies = new long[count];
        AtomicInteger received = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);

        Thread poller = new Thread(() -> {
            long committedOffset = -1;
            while (running.get()) {
                try {
                    String pullJson = "{\"group\":\"" + group + "\",\"topic\":\"" + topic
                            + "\",\"queueId\":0,\"maxMessages\":64,\"maxWaitMs\":2000}";
                    HttpResponse<String> response = client.send(postJson(baseUrl + "/api/v1/pull", pullJson),
                            HttpResponse.BodyHandlers.ofString());
                    JsonNode messages = MAPPER.readTree(response.body()).path("data").path("messages");
                    if (messages.isEmpty()) {
                        continue;
                    }
                    for (JsonNode message : messages) {
                        long sentOffsetNanos = Long.parseLong(new String(
                                Base64.getDecoder().decode(message.path("bodyBase64").asText()),
                                StandardCharsets.UTF_8));
                        int index = received.getAndIncrement();
                        if (index < count) {
                            latencies[index] = System.nanoTime() - nanoBase - sentOffsetNanos;
                        }
                        committedOffset = message.path("offset").asLong();
                        if (received.get() >= count) {
                            running.set(false);
                            done.countDown();
                            break;
                        }
                    }
                    if (committedOffset >= 0) {
                        String ackJson = "{\"group\":\"" + group + "\",\"topic\":\"" + topic
                                + "\",\"queueId\":0,\"offset\":" + committedOffset + "}";
                        client.send(postJson(baseUrl + "/api/v1/ack", ackJson),
                                HttpResponse.BodyHandlers.ofString());
                    }
                } catch (Exception e) {
                    // ignore and retry
                }
            }
        }, "latency-poller");
        poller.setDaemon(true);
        poller.start();
        Thread.sleep(300);

        for (int i = 0; i < count; i++) {
            String body = String.valueOf(System.nanoTime() - nanoBase);
            String produceJson = "{\"topic\":\"" + topic + "\",\"queueId\":0,\"key\":\"k" + i
                    + "\",\"bodyBase64\":\"" + Base64.getEncoder().encodeToString(
                    body.getBytes(StandardCharsets.UTF_8)) + "\",\"delayMs\":0}";
            client.send(postJson(baseUrl + "/api/v1/produce", produceJson),
                    HttpResponse.BodyHandlers.ofString());
            Thread.sleep(5);
        }

        if (!done.await(60, TimeUnit.SECONDS)) {
            System.out.println("[WARN] 超时，仅收到 " + received.get() + "/" + count + " 条");
        }
        running.set(false);
        poller.join(2000);

        int validCount = Math.min(received.get(), count);
        long[] valid = Arrays.copyOf(latencies, validCount);
        Arrays.sort(valid);
        if (validCount == 0) {
            System.out.println("[RESULT] 没有收到消息");
            return;
        }
        System.out.printf("[E2E-LATENCY] count=%d avg=%.2fms p50=%.2fms p90=%.2fms p99=%.2fms max=%.2fms%n",
                validCount,
                Arrays.stream(valid).average().orElse(0) / 1e6,
                valid[validCount / 2] / 1e6,
                valid[(int) (validCount * 0.90)] / 1e6,
                valid[(int) (validCount * 0.99)] / 1e6,
                valid[validCount - 1] / 1e6);
    }

    private static void createTopic(HttpClient client, String baseUrl, String topic) throws Exception {
        String body = "{\"topic\":\"" + topic + "\",\"queueCount\":1,\"retentionHours\":24}";
        HttpResponse<String> response = client.send(postJson(baseUrl + "/api/v1/topics", body),
                HttpResponse.BodyHandlers.ofString());
        System.out.println("[TOPIC] " + response.body());
    }

    private static HttpRequest postJson(String url, String body) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
    }
}
