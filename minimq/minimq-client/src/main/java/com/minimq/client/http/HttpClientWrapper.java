package com.minimq.client.http;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 轻量 HTTP 客户端封装：负责 JSON 编解码、统一响应解包、失败重试。
 * <p>
 * 重试只针对网络异常 / 5xx：因为 MiniMQ 的投递语义是"至少一次"，
 * 超时重试可能产生重复消息，消费端通过幂等去重兜底。
 */
public class HttpClientWrapper implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(HttpClientWrapper.class);

    private final ObjectMapper mapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final int requestTimeoutMs;
    private final int retryTimes;
    private final long retryBackoffMs;

    public HttpClientWrapper(String brokerUrl, int connectTimeoutMs, int requestTimeoutMs,
                             int retryTimes, long retryBackoffMs) {
        if (brokerUrl == null || brokerUrl.isBlank()) {
            throw new IllegalArgumentException("brokerUrl must not be blank");
        }
        this.baseUrl = brokerUrl.endsWith("/") ? brokerUrl.substring(0, brokerUrl.length() - 1) : brokerUrl;
        this.requestTimeoutMs = requestTimeoutMs;
        this.retryTimes = Math.max(0, retryTimes);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
        this.mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    public <T> T post(String path, Object body, Class<T> type) {
        return post(path, body, mapper.getTypeFactory().constructType(type));
    }

    public <T> T post(String path, Object body, JavaType type) {
        JsonNode data = execute("POST", path, body, Map.of());
        return convert(data, type);
    }

    public <T> T get(String path, Map<String, String> query, Class<T> type) {
        JsonNode data = execute("GET", path, null, query);
        return convert(data, mapper.getTypeFactory().constructType(type));
    }

    public <T> List<T> getList(String path, Map<String, String> query, Class<T> elementType) {
        JsonNode data = execute("GET", path, null, query);
        JavaType listType = mapper.getTypeFactory()
                .constructCollectionType(List.class, mapper.getTypeFactory().constructType(elementType));
        if (data == null || data.isNull()) {
            return List.of();
        }
        List<T> list = mapper.convertValue(data, listType);
        return list == null ? List.of() : list;
    }

    public void postVoid(String path, Object body) {
        execute("POST", path, body, Map.of());
    }

    public void delete(String path) {
        execute("DELETE", path, null, Map.of());
    }

    private JsonNode execute(String method, String path, Object body, Map<String, String> query) {
        String url = buildUrl(path, query);
        String payload = null;
        if (body != null) {
            try {
                payload = mapper.writeValueAsString(body);
            } catch (Exception e) {
                throw new MiniMQException(ErrorCode.INTERNAL_ERROR, "JSON 序列化失败", e);
            }
        }
        Exception lastError = null;
        for (int attempt = 0; attempt <= retryTimes; attempt++) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(requestTimeoutMs))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .header("Accept", "application/json")
                        .header(MQConstants.HEADER_CLIENT_ID, "minimq-client");
                if ("POST".equals(method)) {
                    builder.POST(HttpRequest.BodyPublishers.ofString(payload == null ? "{}" : payload,
                            StandardCharsets.UTF_8));
                } else if ("DELETE".equals(method)) {
                    builder.DELETE();
                } else {
                    builder.GET();
                }
                HttpResponse<String> response = httpClient.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() >= 500) {
                    throw new IOException("broker http status=" + response.statusCode());
                }
                return unwrap(response.body());
            } catch (IOException e) {
                lastError = e;
                if (attempt < retryTimes) {
                    log.warn("请求 Broker 失败，第 {} 次重试: {} {} - {}", attempt + 1, method, path, e.getMessage());
                    sleep(retryBackoffMs * (attempt + 1));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MiniMQException(ErrorCode.INTERNAL_ERROR, "请求 Broker 被中断", e);
            }
        }
        throw new MiniMQException(ErrorCode.BROKER_UNAVAILABLE,
                "请求 Broker 失败: " + (lastError == null ? "unknown" : lastError.getMessage()), lastError);
    }

    private JsonNode unwrap(String responseBody) throws IOException {
        if (responseBody == null || responseBody.isBlank()) {
            throw new IOException("empty response");
        }
        JsonNode root = mapper.readTree(responseBody);
        int code = root.path("code").asInt(-1);
        if (code != 0) {
            String message = root.path("message").asText("broker error");
            throw new MiniMQException(resolveErrorCode(code), message);
        }
        return root.get("data");
    }

    private ErrorCode resolveErrorCode(int code) {
        for (ErrorCode value : ErrorCode.values()) {
            if (value.getCode() == code) {
                return value;
            }
        }
        return ErrorCode.INTERNAL_ERROR;
    }

    private <T> T convert(JsonNode data, JavaType type) {
        if (data == null || data.isNull()) {
            return null;
        }
        return mapper.convertValue(data, type);
    }

    private String buildUrl(String path, Map<String, String> query) {
        String url = baseUrl + path;
        if (query != null && !query.isEmpty()) {
            StringJoiner joiner = new StringJoiner("&");
            query.forEach((k, v) -> {
                if (v != null) {
                    joiner.add(encode(k) + "=" + encode(v));
                }
            });
            if (joiner.length() > 0) {
                url = url + "?" + joiner;
            }
        }
        return url;
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MiniMQException(ErrorCode.INTERNAL_ERROR, "重试等待被中断", e);
        }
    }

    @Override
    public void close() {
        httpClient.close();
    }
}
