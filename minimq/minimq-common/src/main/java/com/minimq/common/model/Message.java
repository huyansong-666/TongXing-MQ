package com.minimq.common.model;

import java.nio.charset.StandardCharsets;

/**
 * 生产端发送的消息。
 */
public class Message {

    /** 目标 topic */
    public String topic;

    /** 队列编号，-1 表示由 Broker 按 key 哈希 / 轮询分配 */
    public int queueId = -1;

    /** 业务 key，用于分区路由与按 key 检索，可为空 */
    public String key;

    /** 消息体（原始字节，业务通常放 JSON） */
    public byte[] body;

    /** 延迟投递毫秒数，>0 时进入时间轮延迟投递 */
    public long delayMs;

    /** 重试次数（Broker 内部重投时累加，生产端无需关心） */
    public int retryCount;

    public Message() {
    }

    public Message(String topic, String key, byte[] body) {
        this.topic = topic;
        this.key = key;
        this.body = body;
    }

    public static Message of(String topic, String key, String utf8Body) {
        return new Message(topic, key, utf8Body == null ? null : utf8Body.getBytes(StandardCharsets.UTF_8));
    }

    public Message queue(int queueId) {
        this.queueId = queueId;
        return this;
    }

    public Message delay(long delayMs) {
        this.delayMs = delayMs;
        return this;
    }

    public String bodyUtf8() {
        return body == null ? null : new String(body, StandardCharsets.UTF_8);
    }
}
