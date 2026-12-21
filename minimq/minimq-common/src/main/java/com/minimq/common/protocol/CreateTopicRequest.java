package com.minimq.common.protocol;

import com.minimq.common.constant.MQConstants;

/**
 * 创建 Topic 请求。
 */
public class CreateTopicRequest {

    public String topic;
    public int queueCount = MQConstants.DEFAULT_QUEUE_COUNT;
    public int retentionHours = MQConstants.DEFAULT_RETENTION_HOURS;
    public String description;
}
