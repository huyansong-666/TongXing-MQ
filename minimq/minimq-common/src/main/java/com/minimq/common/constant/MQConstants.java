package com.minimq.common.constant;

/**
 * 全局常量。
 */
public final class MQConstants {

    private MQConstants() {
    }

    /** Broker HTTP API 前缀 */
    public static final String API_V1 = "/api/v1";

    /** 死信 Topic 前缀，例如 %DLQ%order-delay */
    public static final String DLQ_TOPIC_PREFIX = "%DLQ%";

    /** 自动创建 Topic 时默认队列数 */
    public static final int DEFAULT_QUEUE_COUNT = 4;

    /** 默认消息保留时长（小时） */
    public static final int DEFAULT_RETENTION_HOURS = 168;

    /** 单条消息体上限 4MB */
    public static final int MAX_MESSAGE_BODY_BYTES = 4 * 1024 * 1024;

    /** 拉取请求默认最大条数 */
    public static final int DEFAULT_PULL_MAX_MESSAGES = 16;

    /** 拉取请求默认最大等待时间（长轮询） */
    public static final long DEFAULT_PULL_MAX_WAIT_MS = 1000L;

    /** 服务端允许的最长挂起时间，防止恶意请求占满线程 */
    public static final long MAX_LONG_POLL_MS = 10_000L;

    /** Topic / 消费组名称规则 */
    public static final String NAME_PATTERN = "^[A-Za-z0-9_%.-]{1,64}$";

    /**
     * 消息状态：正常
     */
    public static final int RETRY_FLAG_NORMAL = 0;

    /** 请求头：调用方标识（用于日志排查） */
    public static final String HEADER_CLIENT_ID = "X-MiniMQ-Client";
}
