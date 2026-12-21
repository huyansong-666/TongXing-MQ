package com.minimq.common.protocol;

/**
 * 消费组位点信息（含堆积量）。
 */
public class GroupOffsetInfo {

    public String group;
    public String topic;
    public int queueId;
    public long committedOffset;
    public long maxOffset;
    public long lag;
}
