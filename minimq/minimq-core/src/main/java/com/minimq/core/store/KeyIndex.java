package com.minimq.core.store;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息 key 索引（内存哈希 + offset 列表）。
 * <p>
 * 只是为了演示"按业务 key 检索"：写入量大的场景应该改成磁盘哈希索引或 ES。
 * 这里限制 key 数量与单 key 的消息条数，避免内存无限增长。
 */
public class KeyIndex {

    private static final int MAX_KEYS = 100_000;
    private static final int MAX_OFFSETS_PER_KEY = 1_000;

    private final Map<String, List<Long>> index = new HashMap<>();
    private int totalOffsets;

    public synchronized void add(String key, long offset) {
        if (key == null || key.isEmpty()) {
            return;
        }
        List<Long> offsets = index.get(key);
        if (offsets == null) {
            if (index.size() >= MAX_KEYS) {
                return;
            }
            offsets = new ArrayList<>(4);
            index.put(key, offsets);
        }
        if (offsets.size() >= MAX_OFFSETS_PER_KEY) {
            return;
        }
        offsets.add(offset);
        totalOffsets++;
    }

    public synchronized List<Long> lookup(String key) {
        List<Long> offsets = index.get(key);
        return offsets == null ? List.of() : new ArrayList<>(offsets);
    }

    public synchronized int keyCount() {
        return index.size();
    }

    public synchronized int offsetCount() {
        return totalOffsets;
    }

    public synchronized void clear() {
        index.clear();
        totalOffsets = 0;
    }
}
