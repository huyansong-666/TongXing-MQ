package com.minimq.core.store;

/**
 * 一条消息在存储层的逻辑表示（不含物理位置）。
 */
public class MessageRecord {

    public long offset;
    public long timestamp;
    public int retryCount;
    public String key;
    public byte[] body;
    /** 该消息在文件中的总字节数（编码后） */
    public int size;

    public MessageRecord() {
    }

    public MessageRecord(long offset, long timestamp, int retryCount, String key, byte[] body) {
        this.offset = offset;
        this.timestamp = timestamp;
        this.retryCount = retryCount;
        this.key = key;
        this.body = body;
    }
}
