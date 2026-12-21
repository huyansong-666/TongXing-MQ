package com.minimq.common.protocol;

/**
 * 生产消息响应。
 */
public class ProduceResponse {

    public String msgId;
    public String topic;
    public int queueId;
    /** 消息 offset；延迟消息此时尚未落盘，返回 -1 */
    public long offset = -1;
    public long timestamp;
    /** 是否为延迟消息（只在到期后才真正写入队列） */
    public boolean scheduled;
}
