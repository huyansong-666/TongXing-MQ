package com.tongji.counter.event;

import lombok.Data;

/**
 * 计数事件模型。
 *
 * <p>用于描述一次状态变化导致的计数增量（如点赞 +1 / 取消点赞 -1），
 * 由生产者发送到 MiniMQ 的 counter-events，消费者聚合后折叠到汇总计数。</p>
 *
 * <p><b>eventId 是幂等的关键</b>：MQ 是至少一次投递，同一条消息可能被重复消费
 * （网络超时导致 ACK 丢失、broker 重投、重试队列回灌）。
 * 消费端用 {@code SETNX dedup:counter:{eventId}} 做去重，保证"同一次状态变化只加一次"。
 * 它由生产端（CounterServiceImpl）在状态真正切换时生成，天然"一次业务动作 = 一个 eventId"。</p>
 */
@Data
public class CounterEvent {

    /** 事件唯一 ID（UUID），消费端幂等键。 */
    private String eventId;

    private String entityType;
    private String entityId;
    private String metric; // like | fav（指标名称）
    private int idx; // schema index（见 CounterSchema.NAME_TO_IDX）
    private long userId;
    private int delta; // +1 / -1

    public CounterEvent() {
    }

    public CounterEvent(String eventId, String entityType, String entityId, String metric,
                        int idx, long userId, int delta) {
        this.eventId = eventId;
        this.entityType = entityType;
        this.entityId = entityId;
        this.metric = metric;
        this.idx = idx;
        this.userId = userId;
        this.delta = delta;
    }

    public static CounterEvent of(String eventId, String entityType, String entityId, String metric,
                                  int idx, long userId, int delta) {
        return new CounterEvent(eventId, entityType, entityId, metric, idx, userId, delta);
    }
}
