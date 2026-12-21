package com.minimq.core.delay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DelayServiceTest {

    @Test
    void shouldExecuteDelayedTasksInExpectedOrder() throws Exception {
        try (DelayService service = new DelayService(50, 20)) {
            List<Long> executedAt = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch latch = new CountDownLatch(3);
            long start = System.currentTimeMillis();
            service.schedule(120, () -> {
                executedAt.add(System.currentTimeMillis() - start);
                latch.countDown();
            });
            service.schedule(450, () -> {
                executedAt.add(System.currentTimeMillis() - start);
                latch.countDown();
            });
            service.schedule(900, () -> {
                executedAt.add(System.currentTimeMillis() - start);
                latch.countDown();
            });

            assertTrue(latch.await(5, TimeUnit.SECONDS), "所有延迟任务应在 5s 内执行");
            assertEquals(3, executedAt.size());
            // 时间轮精度是一个 tick（50ms）：任务会被放进“当前槽 + ceil(delay/tick)”，
            // 如果入槽时当前 tick 已经走了一半，实际触发最多早一个 tick。
            // 断言必须把这个粒度算进去，否则在慢机器/调度抖动时会偶发失败。
            long tick = 50;
            assertTrue(executedAt.get(0) >= 120 - tick, "第一个任务执行过早: " + executedAt.get(0));
            assertTrue(executedAt.get(1) >= 450 - tick, "第二个任务执行过早: " + executedAt.get(1));
            assertTrue(executedAt.get(2) >= 900 - tick, "第三个任务执行过早: " + executedAt.get(2));
            assertTrue(executedAt.get(0) <= executedAt.get(1));
            assertTrue(executedAt.get(1) <= executedAt.get(2));
        }
    }

    @Test
    void shouldSupportDelayLongerThanFirstWheelInterval() throws Exception {
        // tick=10ms * 10 = 100ms 一层；2.5s 需要落入上层时间轮
        try (DelayService service = new DelayService(10, 10)) {
            CountDownLatch latch = new CountDownLatch(1);
            long start = System.currentTimeMillis();
            List<Long> executedAt = new ArrayList<>();
            service.schedule(2500, () -> {
                executedAt.add(System.currentTimeMillis() - start);
                latch.countDown();
            });
            assertTrue(latch.await(8, TimeUnit.SECONDS));
            assertTrue(executedAt.get(0) >= 2400, "执行过早: " + executedAt.get(0));
        }
    }

    @Test
    void shouldExecuteZeroDelayImmediately() throws Exception {
        try (DelayService service = new DelayService(50, 20)) {
            CountDownLatch latch = new CountDownLatch(1);
            service.schedule(0, latch::countDown);
            assertTrue(latch.await(2, TimeUnit.SECONDS));
            assertEquals(1, service.scheduledCount());
        }
    }
}
