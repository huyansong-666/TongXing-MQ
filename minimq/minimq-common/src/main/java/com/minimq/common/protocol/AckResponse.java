package com.minimq.common.protocol;

/**
 * ACK 响应：返回提交后的位点。
 */
public class AckResponse {

    public long committedOffset;

    public AckResponse() {
    }

    public AckResponse(long committedOffset) {
        this.committedOffset = committedOffset;
    }
}
