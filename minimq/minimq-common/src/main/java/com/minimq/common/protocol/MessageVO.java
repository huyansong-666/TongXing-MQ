package com.minimq.common.protocol;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 消息视图（查询接口与拉取接口共用的协议模型）。
 */
public class MessageVO {

    public String msgId;
    public String topic;
    public int queueId;
    public long offset;
    public long timestamp;
    public int retryCount;
    public String key;
    public String bodyBase64;

    public String bodyUtf8() {
        return bodyBase64 == null ? null : new String(Base64.getDecoder().decode(bodyBase64), StandardCharsets.UTF_8);
    }

    public byte[] bodyBytes() {
        return bodyBase64 == null ? null : Base64.getDecoder().decode(bodyBase64);
    }
}
