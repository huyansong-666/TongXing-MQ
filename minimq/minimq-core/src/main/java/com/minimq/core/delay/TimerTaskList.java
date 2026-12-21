package com.minimq.core.delay;

import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 时间轮的一个槽位（桶）：内部是双向链表，实现 {@link Delayed} 以便被 DelayQueue 驱动。
 */
public class TimerTaskList implements Delayed {

    private final AtomicLong expiration = new AtomicLong(-1);
    private final TimerTaskEntry root = new TimerTaskEntry(null, -1);

    public TimerTaskList() {
        root.next = root;
        root.prev = root;
    }

    public boolean setExpiration(long expirationMs) {
        return expiration.getAndSet(expirationMs) != expirationMs;
    }

    public long getExpiration() {
        return expiration.get();
    }

    public void add(TimerTaskEntry entry) {
        synchronized (this) {
            if (entry.list != null) {
                entry.list.remove(entry);
            }
            entry.next = root;
            entry.prev = root.prev;
            entry.prev.next = entry;
            root.prev = entry;
            entry.list = this;
        }
    }

    public boolean remove(TimerTaskEntry entry) {
        synchronized (this) {
            if (entry.list != this) {
                return false;
            }
            entry.next.prev = entry.prev;
            entry.prev.next = entry.next;
            entry.list = null;
            return true;
        }
    }

    /** 清空桶并把每个任务交给回调（用于重新加入时间轮） */
    public void flush(Consumer<TimerTaskEntry> function) {
        synchronized (this) {
            TimerTaskEntry entry = root.next;
            while (entry != root) {
                TimerTaskEntry nextEntry = entry.next;
                remove(entry);
                function.accept(entry);
                entry = nextEntry;
            }
        }
        expiration.set(-1);
    }

    public boolean isEmpty() {
        synchronized (this) {
            return root.next == root;
        }
    }

    @Override
    public long getDelay(TimeUnit unit) {
        return unit.convert(Math.max(getExpiration() - System.currentTimeMillis(), 0), TimeUnit.MILLISECONDS);
    }

    @Override
    public int compareTo(Delayed other) {
        return Long.compare(getExpiration(), ((TimerTaskList) other).getExpiration());
    }
}
