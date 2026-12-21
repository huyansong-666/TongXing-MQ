package com.minimq.common.protocol;

/**
 * 队列（分区）信息。
 */
public class QueueInfo {

    public int queueId;
    public long firstOffset;
    /** 下一条待写入的 offset，即 maxOffset（不含） */
    public long nextOffset;
    public long messageCount;
    public long sizeBytes;

    public QueueInfo() {
    }

    public QueueInfo(int queueId, long firstOffset, long nextOffset, long messageCount, long sizeBytes) {
        this.queueId = queueId;
        this.firstOffset = firstOffset;
        this.nextOffset = nextOffset;
        this.messageCount = messageCount;
        this.sizeBytes = sizeBytes;
    }
}
