package com.minimq.common.protocol;

/**
 * 消费失败（NACK）请求：Broker 按重试策略把消息重新投递或转入死信队列。
 */
public class NackRequest {
    public String memberId;
    public String generation;

    public String group;
    public String topic;
    public int queueId;
    public long offset;
    /** 失败原因，便于排查 */
    public String reason;
}
