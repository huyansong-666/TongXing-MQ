package com.minimq.common.model;

import com.minimq.common.protocol.MessageVO;
import com.minimq.common.util.MessageId;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 存储层读出的消息（带物理 offset 等信息）。
 */
public class StoredMessage {

    public String topic;
    public int queueId;
    public long offset;
    public long timestamp;
    public int retryCount;
    public String key;
    public byte[] body;

    public StoredMessage() {
    }

    public StoredMessage(String topic, int queueId, long offset, long timestamp, int retryCount, String key, byte[] body) {
        this.topic = topic;
        this.queueId = queueId;
        this.offset = offset;
        this.timestamp = timestamp;
        this.retryCount = retryCount;
        this.key = key;
        this.body = body;
    }

    public String msgId() {
        return MessageId.of(topic, queueId, offset);
    }

    public String bodyUtf8() {
        return body == null ? null : new String(body, StandardCharsets.UTF_8);
    }

    /** 转换成对外协议模型（消息体 Base64 编码，避免二进制被 JSON 破坏） */
    public MessageVO toVO() {
        MessageVO vo = new MessageVO();
        vo.msgId = msgId();
        vo.topic = topic;
        vo.queueId = queueId;
        vo.offset = offset;
        vo.timestamp = timestamp;
        vo.retryCount = retryCount;
        vo.key = key;
        vo.bodyBase64 = body == null ? null : Base64.getEncoder().encodeToString(body);
        return vo;
    }
}
