package com.minimq.core.store;

/**
 * 刷盘模式。
 * <ul>
 *     <li>ASYNC：后台定时 force，吞吐高，宕机可能丢最近未刷盘消息</li>
 *     <li>SYNC：每条消息写入后 force，可靠性高，吞吐低</li>
 * </ul>
 */
public enum FlushMode {
    ASYNC,
    SYNC
}
