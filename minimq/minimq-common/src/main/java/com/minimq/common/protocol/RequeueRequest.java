package com.minimq.common.protocol;

/**
 * 死信重投请求：把死信 Topic 中某条消息重新投回原 Topic。
 */
public class RequeueRequest {

    public String dlqTopic;
    /** 死信消息所在队列 */
    public int queueId;
    public long offset;
    /** 可选：重新投递延迟 */
    public long delayMs;
}
