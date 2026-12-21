package com.minimq.common.model;

/**
 * Topic 配置（持久化在数据目录的 topic.properties 中）。
 */
public class TopicConfig {

    public String topic;
    public int queueCount;
    public int retentionHours;

    public TopicConfig() {
    }

    public TopicConfig(String topic, int queueCount, int retentionHours) {
        this.topic = topic;
        this.queueCount = queueCount;
        this.retentionHours = retentionHours;
    }
}
