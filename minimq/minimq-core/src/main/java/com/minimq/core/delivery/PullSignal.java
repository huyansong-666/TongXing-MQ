package com.minimq.core.delivery;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 长轮询等待器：消费者没有新消息时在这里挂起，生产端写入后唤醒。
 */
public class PullSignal {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition condition = lock.newCondition();
    private int waiters;

    /** 生产端调用：只有存在等待者时才唤醒，避免无谓开销 */
    public void signal() {
        lock.lock();
        try {
            if (waiters > 0) {
                condition.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * 消费端调用：等待指定时间；返回是否被提前唤醒。
     */
    public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        lock.lock();
        try {
            waiters++;
            try {
                return condition.await(timeout, unit);
            } finally {
                waiters--;
            }
        } finally {
            lock.unlock();
        }
    }

    public int waiters() {
        lock.lock();
        try {
            return waiters;
        } finally {
            lock.unlock();
        }
    }
}
