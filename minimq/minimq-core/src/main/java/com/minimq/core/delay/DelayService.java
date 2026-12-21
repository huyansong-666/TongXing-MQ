package com.minimq.core.delay;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.DelayQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * 延迟投递服务：内部维护分层时间轮 + 驱动线程。
 * <p>
 * 支持延迟消息、消费失败重试退避两类场景。任务到期后提交到虚拟线程池执行，
 * 避免耗时任务阻塞时间轮推进。
 */
public class DelayService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DelayService.class);

    private final DelayQueue<TimerTaskList> delayQueue = new DelayQueue<>();
    private final TimingWheel timingWheel;
    private final ExecutorService taskExecutor;
    private final Thread worker;
    private final AtomicBoolean running = new AtomicBoolean(true);

    private final LongAdder scheduledCounter = new LongAdder();
    private final LongAdder executedCounter = new LongAdder();

    public DelayService(long tickMs, int wheelSize) {
        this.taskExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.timingWheel = new TimingWheel(tickMs, wheelSize, System.currentTimeMillis(), delayQueue, taskExecutor);
        this.worker = new Thread(this::run, "minimq-delay-worker");
        this.worker.setDaemon(true);
        this.worker.start();
        log.info("DelayService 启动: tickMs={}, wheelSize={}, intervalMs={}", tickMs, wheelSize,
                timingWheel.interval());
    }

    /** 提交延迟任务（毫秒） */
    public void schedule(long delayMs, Runnable task) {
        if (!running.get()) {
            return;
        }
        long expiration = System.currentTimeMillis() + Math.max(0, delayMs);
        TimerTask timerTask = task::run;
        scheduledCounter.increment();
        timingWheel.add(new TimerTaskEntry(timerTask, expiration));
    }

    private void run() {
        while (running.get()) {
            try {
                TimerTaskList bucket = delayQueue.poll(500, TimeUnit.MILLISECONDS);
                if (bucket == null) {
                    continue;
                }
                long expiration = bucket.getExpiration();
                if (expiration <= 0) {
                    continue;
                }
                timingWheel.advanceClock(expiration);
                bucket.flush(entry -> {
                    if (!entry.cancelled()) {
                        timingWheel.add(entry);
                    }
                });
                executedCounter.increment();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.error("时间轮调度异常", e);
            }
        }
        log.info("DelayService 停止");
    }

    public long scheduledCount() {
        return scheduledCounter.sum();
    }

    public long executedBuckets() {
        return executedCounter.sum();
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        worker.interrupt();
        try {
            worker.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        taskExecutor.shutdownNow();
    }
}
