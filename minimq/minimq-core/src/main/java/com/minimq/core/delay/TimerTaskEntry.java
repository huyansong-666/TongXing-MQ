package com.minimq.core.delay;

/**
 * 时间轮中的一个任务节点（同时作为时间轮桶内双向链表节点）。
 */
public class TimerTaskEntry {

    public final TimerTask task;
    public final long expirationMs;

    TimerTaskList list;
    TimerTaskEntry next;
    TimerTaskEntry prev;
    private volatile boolean cancelled;

    public TimerTaskEntry(TimerTask task, long expirationMs) {
        this.task = task;
        this.expirationMs = expirationMs;
    }

    public boolean cancelled() {
        return cancelled;
    }

    public void cancel() {
        cancelled = true;
    }

    void remove() {
        if (list != null) {
            list.remove(this);
        }
    }
}
