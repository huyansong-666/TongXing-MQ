package com.minimq.common.protocol;

/**
 * 消费 ACK 请求：确认 offset 这条消息已成功消费，Broker 推进位点到 offset+1。
 */
public class AckRequest {
    public String memberId;
    public String generation;

    public String group;
    public String topic;
    public int queueId;
    public long offset;
}
