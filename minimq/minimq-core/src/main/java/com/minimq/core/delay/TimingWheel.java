package com.minimq.core.delay;

import java.util.concurrent.DelayQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 分层时间轮（参考业界主流分层时间轮实现）。
 * <p>
 * 每个时间轮覆盖 [currentTime, currentTime + tickMs * wheelSize)；
 * 超出范围的延迟任务放入上一层（overflow）时间轮，上层滚动时把任务重新下放到下层。
 * 相比"定时扫描所有任务"，时间轮插入/删除是 O(1)，到期执行也只需要处理当前槽位。
 */
public class TimingWheel {

    private final long tickMs;
    private final int wheelSize;
    private final long interval;
    private final TimerTaskList[] buckets;
    private final DelayQueue<TimerTaskList> delayQueue;
    private final ExecutorService taskExecutor;
    private final AtomicLong currentTimeMs;
    private volatile TimingWheel overflowWheel;

    public TimingWheel(long tickMs, int wheelSize, long startMs, DelayQueue<TimerTaskList> delayQueue,
                       ExecutorService taskExecutor) {
        this.tickMs = tickMs;
        this.wheelSize = wheelSize;
        this.interval = tickMs * wheelSize;
        this.delayQueue = delayQueue;
        this.taskExecutor = taskExecutor;
        this.currentTimeMs = new AtomicLong(startMs);
        this.buckets = new TimerTaskList[wheelSize];
        for (int i = 0; i < wheelSize; i++) {
            buckets[i] = new TimerTaskList();
        }
    }

    public synchronized void add(TimerTaskEntry entry) {
        if (entry.cancelled()) {
            return;
        }
        long expiration = entry.expirationMs;
        long now = currentTimeMs.get();
        if (expiration < now + tickMs) {
            // 已经到期（或延迟小于一个 tick）：直接执行
            taskExecutor.execute(() -> {
                if (!entry.cancelled()) {
                    entry.task.run();
                }
            });
        } else if (expiration < now + interval) {
            long virtualId = expiration / tickMs;
            int bucketIndex = (int) (virtualId % wheelSize);
            TimerTaskList bucket = buckets[bucketIndex];
            bucket.add(entry);
            if (bucket.setExpiration(virtualId * tickMs)) {
                delayQueue.offer(bucket);
            }
        } else {
            if (overflowWheel == null) {
                addOverflowWheel();
            }
            overflowWheel.add(entry);
        }
    }

    private void addOverflowWheel() {
        if (overflowWheel == null) {
            overflowWheel = new TimingWheel(tickMs * wheelSize, wheelSize, currentTimeMs.get(),
                    delayQueue, taskExecutor);
        }
    }

    public synchronized void advanceClock(long timeMs) {
        if (timeMs >= currentTimeMs.get() + tickMs) {
            currentTimeMs.set(timeMs - (timeMs % tickMs));
            if (overflowWheel != null) {
                overflowWheel.advanceClock(currentTimeMs.get());
            }
        }
    }

    public long currentTimeMs() {
        return currentTimeMs.get();
    }

    public long tickMs() {
        return tickMs;
    }

    public long interval() {
        return interval;
    }
}
