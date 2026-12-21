package com.minimq.common.protocol;

/**
 * 生产消息请求（HTTP/JSON）。
 */
public class ProduceRequest {

    public String topic;
    /** -1 表示由 Broker 自动分配队列 */
    public int queueId = -1;
    public String key;
    /** 消息体 Base64（Jackson 对 byte[] 默认也是 Base64，这里显式字符串方便跨语言） */
    public String bodyBase64;
    /** 延迟投递毫秒数，0 表示立即投递 */
    public long delayMs;
}
