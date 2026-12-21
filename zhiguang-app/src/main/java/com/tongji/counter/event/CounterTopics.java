package com.tongji.counter.event;

/**
 * 计数事件主题常量。
 */
public final class CounterTopics {
    /** 计数事件主题（点赞/收藏等增量），由 broker 建 4 个队列。 */
    public static final String EVENTS = "counter-events";

    private CounterTopics() {
    }
}
