package com.minimq.common.protocol;

/**
 * NACK 响应，action 取值：RETRY（重新投递）/ DLQ（进入死信队列）。
 */
public class NackResponse {

    public String action;
    public int retryCount;
    public long nextDelayMs;
    public long committedOffset;

    public NackResponse() {
    }

    public NackResponse(String action, int retryCount, long nextDelayMs, long committedOffset) {
        this.action = action;
        this.retryCount = retryCount;
        this.nextDelayMs = nextDelayMs;
        this.committedOffset = committedOffset;
    }
}
