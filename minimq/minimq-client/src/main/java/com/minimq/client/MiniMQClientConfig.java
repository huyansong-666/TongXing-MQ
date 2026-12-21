package com.minimq.client;

/**
 * 客户端配置。
 */
public class MiniMQClientConfig {

    /** Broker 地址，例如 http://127.0.0.1:18700 */
    public String brokerUrl = "http://127.0.0.1:18700";
    public boolean coordinated;
    public int connectTimeoutMs = 3000;
    public int requestTimeoutMs = 5000;
    /** 网络失败重试次数（注意：生产端重试可能导致重复消息，消费端需幂等） */
    public int retryTimes = 2;
    public long retryBackoffMs = 200;

    public MiniMQClientConfig() {
    }

    public MiniMQClientConfig(String brokerUrl) {
        this.brokerUrl = brokerUrl;
    }

    public static MiniMQClientConfig of(String brokerUrl) {
        return new MiniMQClientConfig(brokerUrl);
    }

    public MiniMQClientConfig timeout(int requestTimeoutMs) {
        this.requestTimeoutMs = requestTimeoutMs;
        return this;
    }

    public MiniMQClientConfig retry(int retryTimes, long retryBackoffMs) {
        this.retryTimes = retryTimes;
        this.retryBackoffMs = retryBackoffMs;
        return this;
    }
}
