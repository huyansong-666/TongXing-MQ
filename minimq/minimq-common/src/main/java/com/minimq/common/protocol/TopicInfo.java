package com.minimq.common.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Topic 信息。
 */
public class TopicInfo {

    public String topic;
    public int queueCount;
    public int retentionHours;
    public List<QueueInfo> queues = new ArrayList<>();

    public long totalMessages() {
        long total = 0;
        for (QueueInfo queue : queues) {
            total += queue.messageCount;
        }
        return total;
    }
}
