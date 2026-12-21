package com.minimq.common.protocol;

import com.minimq.common.constant.MQConstants;

/**
 * 拉取消息请求（长轮询）。
 */
public class PullRequest {
    public String memberId;
    public String generation;

    public String group;
    public String topic;
    public int queueId;
    public int maxMessages = MQConstants.DEFAULT_PULL_MAX_MESSAGES;
    public long maxWaitMs = MQConstants.DEFAULT_PULL_MAX_WAIT_MS;
}
