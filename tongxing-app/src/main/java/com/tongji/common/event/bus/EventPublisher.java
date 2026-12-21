package com.tongji.common.event.bus;

/**
 * 领域事件总线抽象。
 *
 * <p>业务代码只依赖这个接口，不感知底层是哪个 MQ。当前实现是
 * {@link MiniMQEventPublisher}（自研 MiniMQ，独立 broker 进程，HTTP 协议）。</p>
 *
 * <p>语义约定：<b>至少一次（at-least-once）</b>。发送失败只记录日志、不抛异常，
 * 避免"MQ 抖动把已经提交的业务事务回滚掉"；因此消费端必须做幂等
 * （关系事件靠 Redis 去重键，索引事件靠文档 ID 覆盖写，计数事件靠 eventId 去重）。</p>
 */
public interface EventPublisher {

    /**
     * 发送一条消息。
     *
     * @param topic   主题
     * @param key     分区键，null 表示交给 broker 轮询分配；相同 key 会落到同一队列，从而保证局部有序
     * @param payload 消息体（统一 UTF-8 JSON 字符串）
     */
    void send(String topic, String key, String payload);

    /**
     * 严格投递：失败时抛出异常，由调用方决定重试。
     *
     * <p>给 Outbox Relay 用。{@link #send} 是“尽力而为”（失败只记日志），
     * 适合事务提交后的旁路通知；而 Relay 必须知道投递结果，才能决定把消息
     * 标记为 SENT 还是按退避策略重试。两种语义不能混用。</p>
     *
     * @throws RuntimeException broker 不可达、超时或返回错误时抛出
     */
    void sendStrict(String topic, String key, String payload);

    /**
     * {@link #send(String, String, String)} 的别名，语义上更贴近"发布事件"。
     */
    default void publish(String topic, String key, String payload) {
        send(topic, key, payload);
    }
}
