package com.minimq.client;

import com.minimq.client.http.HttpClientWrapper;
import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.protocol.ProduceRequest;
import com.minimq.common.protocol.ProduceResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 生产者：同步发送 + 异步发送 + 延迟消息。
 */
public class MiniMQProducer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(MiniMQProducer.class);

    private final MiniMQClientConfig config;
    private final HttpClientWrapper http;
    private final ExecutorService asyncExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public MiniMQProducer(MiniMQClientConfig config) {
        this.config = config;
        this.http = new HttpClientWrapper(config.brokerUrl, config.connectTimeoutMs,
                config.requestTimeoutMs, config.retryTimes, config.retryBackoffMs);
    }

    /** 同步发送，返回 offset 与 msgId */
    public ProduceResponse send(Message message) {
        validate(message);
        ProduceRequest request = new ProduceRequest();
        request.topic = message.topic;
        request.queueId = message.queueId;
        request.key = message.key;
        request.bodyBase64 = message.body == null ? null : Base64.getEncoder().encodeToString(message.body);
        request.delayMs = message.delayMs;
        ProduceResponse response = http.post(MQConstants.API_V1 + "/produce", request, ProduceResponse.class);
        log.debug("produce topic={} queue={} offset={} msgId={}", message.topic,
                response == null ? -1 : response.queueId, response == null ? -1 : response.offset,
                response == null ? null : response.msgId);
        return response;
    }

    public ProduceResponse send(String topic, String key, String utf8Body) {
        return send(utf8BodyMessage(topic, key, utf8Body, 0));
    }

    public ProduceResponse sendDelayed(String topic, String key, String utf8Body, long delayMs) {
        return send(utf8BodyMessage(topic, key, utf8Body, delayMs));
    }

    /** 异步发送：内部用虚拟线程，返回的 future 不会抛出受检异常 */
    public CompletableFuture<ProduceResponse> sendAsync(Message message) {
        return CompletableFuture.supplyAsync(() -> send(message), asyncExecutor);
    }

    public CompletableFuture<ProduceResponse> sendAsync(String topic, String key, String utf8Body) {
        return sendAsync(utf8BodyMessage(topic, key, utf8Body, 0));
    }

    private Message utf8BodyMessage(String topic, String key, String utf8Body, long delayMs) {
        Message message = new Message(topic, key, utf8Body == null ? null : utf8Body.getBytes(StandardCharsets.UTF_8));
        message.delayMs = delayMs;
        return message;
    }

    private void validate(Message message) {
        if (message == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "message must not be null");
        }
        if (message.topic == null || message.topic.isBlank()) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "topic must not be blank");
        }
        if (message.body == null) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "body must not be null");
        }
        if (message.body.length > MQConstants.MAX_MESSAGE_BODY_BYTES) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST,
                    "body too large: " + message.body.length + " > " + MQConstants.MAX_MESSAGE_BODY_BYTES);
        }
        if (message.delayMs < 0) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "delayMs must be >= 0");
        }
    }

    @Override
    public void close() {
        asyncExecutor.shutdown();
        try {
            asyncExecutor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        http.close();
    }
}
