package com.minimq.core.delivery;

import java.util.concurrent.atomic.LongAdder;

/**
 * 单个 Topic 的运行时指标。
 */
public class TopicMetrics {

    public final LongAdder produceCount = new LongAdder();
    public final LongAdder produceBytes = new LongAdder();
    public final LongAdder pulledCount = new LongAdder();
    public final LongAdder ackCount = new LongAdder();
    public final LongAdder nackCount = new LongAdder();
    public final LongAdder dlqCount = new LongAdder();
}
