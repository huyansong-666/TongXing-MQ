package com.minimq.common.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Broker 全局统计信息（管控台看板数据源）。
 */
public class BrokerStats {

    public long startTime;
    public long uptimeMs;
    public String flushMode;
    public String dataDir;
    public String version;

    public long totalProduceCount;
    public long totalProduceBytes;
    public long totalPulledCount;
    public long totalAckCount;
    public long totalNackCount;
    public long totalDlqCount;
    public int connectedWaiters;

    public List<TopicStats> topics = new ArrayList<>();
    public List<String> deadLetterTopics = new ArrayList<>();
}
