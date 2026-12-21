package com.minimq.common.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个 Topic 的统计信息。
 */
public class TopicStats {

    public String topic;
    public int queueCount;
    public long produceCount;
    public long produceBytes;
    public long pulledCount;
    public long ackCount;
    public long nackCount;
    public long dlqCount;
    public List<QueueInfo> queues = new ArrayList<>();
    public List<GroupOffsetInfo> groups = new ArrayList<>();
}
