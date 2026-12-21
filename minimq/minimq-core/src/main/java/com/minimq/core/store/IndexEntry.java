package com.minimq.core.store;

/**
 * 稀疏索引项：逻辑 offset -> 物理位置，并冗余时间戳用于按时间检索。
 */
public class IndexEntry {

    public long offset;
    public int position;
    public long timestamp;

    public IndexEntry() {
    }

    public IndexEntry(long offset, int position, long timestamp) {
        this.offset = offset;
        this.position = position;
        this.timestamp = timestamp;
    }
}
