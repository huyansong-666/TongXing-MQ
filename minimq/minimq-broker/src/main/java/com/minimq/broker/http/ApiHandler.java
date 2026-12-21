package com.minimq.broker.http;

import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.protocol.AckRequest;
import com.minimq.common.protocol.ApiResult;
import com.minimq.common.protocol.BrokerStats;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.HealthInfo;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.NackRequest;
import com.minimq.common.protocol.ProduceRequest;
import com.minimq.common.protocol.PullRequest;
import com.minimq.common.protocol.RequeueRequest;
import com.minimq.common.protocol.TopicInfo;
import com.minimq.core.MiniMQBroker;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Broker HTTP API 路由。
 * <p>
 * 设计取舍：所有业务错误也返回 HTTP 200 + {code, message}，让客户端只需处理一种响应结构；
 * 长轮询请求会在虚拟线程上挂起，不占用平台线程。
 */
public class ApiHandler implements HttpHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiHandler.class);

    private final MiniMQBroker broker;
    private final GroupCoordinator groups=new GroupCoordinator(10_000_000_000L);

    public ApiHandler(MiniMQBroker broker) {
        this.broker = broker;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        long start = System.nanoTime();
        try {
            if ("OPTIONS".equalsIgnoreCase(method)) {
                writeJson(exchange, ApiResult.ok());
                return;
            }
            ApiResult<?> result = route(method, path, exchange);
            writeJson(exchange, result);
        } catch (MiniMQException e) {
            log.warn("接口业务异常: {} {} - {}: {}", method, path, e.getErrorCode(), e.getMessage());
            writeJson(exchange, ApiResult.error(e.getErrorCode(), e.getMessage()));
        } catch (Exception e) {
            log.error("接口处理异常: {} {}", method, path, e);
            writeJson(exchange, ApiResult.error(ErrorCode.INTERNAL_ERROR, e.getMessage()));
        } finally {
            long costMs = (System.nanoTime() - start) / 1_000_000;
            if (costMs > 500) {
                log.info("慢请求: {} {} {}ms", method, path, costMs);
            }
            exchange.close();
        }
    }

    private ApiResult<?> route(String method, String path, HttpExchange exchange) throws IOException {
        if (!path.startsWith(MQConstants.API_V1)) {
            throw new MiniMQException(ErrorCode.NOT_FOUND, "no route: " + path);
        }
        String suffix = path.substring(MQConstants.API_V1.length());
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());

        if (suffix.startsWith("/topics/")) {
            String topic = decodeSegment(suffix.substring("/topics/".length()));
            if ("GET".equalsIgnoreCase(method)) {
                return ApiResult.ok(broker.topicInfo(topic));
            }
            if ("DELETE".equalsIgnoreCase(method)) {
                broker.deleteTopic(topic);
                return ApiResult.ok();
            }
            throw methodNotAllowed(method);
        }

        switch (suffix) {
            case "/health" -> {
                HealthInfo health = broker.health();
                return ApiResult.ok(health);
            }
            case "/produce" -> {
                requireMethod(method, "POST");
                ProduceRequest request = readBody(exchange, ProduceRequest.class);
                if (request.bodyBase64 == null) {
                    throw new MiniMQException(ErrorCode.BAD_REQUEST, "bodyBase64 must not be null");
                }
                byte[] body;
                try {
                    body = Base64.getDecoder().decode(request.bodyBase64);
                } catch (IllegalArgumentException e) {
                    throw new MiniMQException(ErrorCode.BAD_REQUEST, "invalid bodyBase64");
                }
                Message message = new Message(request.topic, request.key, body);
                message.queueId = request.queueId;
                message.delayMs = request.delayMs;
                return ApiResult.ok(broker.produce(message));
            }
            case "/group/heartbeat" -> {
                requireMethod(method,"POST");
                var r=readBody(exchange,com.minimq.common.protocol.GroupLease.Beat.class);
                return ApiResult.ok(groups.beat(r,broker.topicInfo(r.topic()).queueCount,System.nanoTime()));
            }
            case "/pull" -> {
                requireMethod(method, "POST");
                var r=readBody(exchange, PullRequest.class);
                groups.guard(r.group,r.topic,r.queueId,r.memberId,r.generation,()->true);
                var response=broker.pull(r);
                return ApiResult.ok(groups.guard(r.group,r.topic,r.queueId,r.memberId,r.generation,()->response));
            }
            case "/ack" -> {
                requireMethod(method, "POST");
                var r=readBody(exchange, AckRequest.class);
                return ApiResult.ok(groups.guard(r.group,r.topic,r.queueId,r.memberId,r.generation,()->broker.ack(r)));
            }
            case "/nack" -> {
                requireMethod(method, "POST");
                var r=readBody(exchange, NackRequest.class);
                return ApiResult.ok(groups.guard(r.group,r.topic,r.queueId,r.memberId,r.generation,()->broker.nack(r)));
            }
            case "/topics" -> {
                if ("POST".equalsIgnoreCase(method)) {
                    return ApiResult.ok(broker.createTopic(readBody(exchange, CreateTopicRequest.class)));
                }
                if ("GET".equalsIgnoreCase(method)) {
                    return ApiResult.ok(broker.listTopics());
                }
                throw methodNotAllowed(method);
            }
            case "/stats" -> {
                requireMethod(method, "GET");
                BrokerStats stats = broker.stats();
                return ApiResult.ok(stats);
            }
            case "/messages" -> {
                requireMethod(method, "GET");
                String topic = required(query, "topic");
                int queueId = parseInt(required(query, "queueId"), "queueId");
                long offset = parseLong(required(query, "offset"), "offset");
                MessageVO vo = broker.getMessage(topic, queueId, offset);
                return ApiResult.ok(vo);
            }
            case "/messages/search" -> {
                requireMethod(method, "GET");
                String topic = required(query, "topic");
                String key = query.get("key");
                Long timestamp = query.containsKey("timestamp") && !query.get("timestamp").isBlank()
                        ? parseLong(query.get("timestamp"), "timestamp") : null;
                int limit = query.containsKey("limit") ? parseInt(query.get("limit"), "limit") : 20;
                List<MessageVO> messages = broker.searchMessages(topic, key, timestamp, limit);
                return ApiResult.ok(messages);
            }
            case "/messages/dlq" -> {
                requireMethod(method, "GET");
                String topic = required(query, "topic");
                int limit = query.containsKey("limit") ? parseInt(query.get("limit"), "limit") : 20;
                return ApiResult.ok(broker.deadLetterMessages(topic, limit));
            }
            case "/offsets" -> {
                requireMethod(method, "GET");
                String group = required(query, "group");
                String topic = required(query, "topic");
                return ApiResult.ok(broker.offsets(group, topic));
            }
            case "/dlq/requeue" -> {
                requireMethod(method, "POST");
                RequeueRequest request = readBody(exchange, RequeueRequest.class);
                return ApiResult.ok(broker.requeue(request));
            }
            default -> throw new MiniMQException(ErrorCode.NOT_FOUND, "no route: " + method + " " + path);
        }
    }

    private <T> T readBody(HttpExchange exchange, Class<T> type) throws IOException {
        byte[] bytes = exchange.getRequestBody().readAllBytes();
        if (bytes.length == 0) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "request body is empty");
        }
        return JsonUtil.read(bytes, type);
    }

    private void writeJson(HttpExchange exchange, ApiResult<?> result) throws IOException {
        byte[] bytes = JsonUtil.write(result);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void requireMethod(String actual, String expected) {
        if (!expected.equalsIgnoreCase(actual)) {
            throw methodNotAllowed(actual);
        }
    }

    private MiniMQException methodNotAllowed(String method) {
        return new MiniMQException(ErrorCode.BAD_REQUEST, "method not allowed: " + method);
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> result = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return result;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            result.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return result;
    }

    private String decodeSegment(String segment) {
        return URLDecoder.decode(segment, StandardCharsets.UTF_8);
    }

    private String required(Map<String, String> query, String key) {
        String value = query.get(key);
        if (value == null || value.isBlank()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "missing query parameter: " + key);
        }
        return value;
    }

    private int parseInt(String value, String field) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "invalid " + field + ": " + value);
        }
    }

    private long parseLong(String value, String field) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "invalid " + field + ": " + value);
        }
    }
}
