package com.tongji.outbox.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 本地消息。
 *
 * <p>一条记录代表“业务事务已经提交、但还没有确认投递到 MiniMQ”的消息。
 * 它与业务数据在同一个 MySQL 事务里写入，因此不会出现“业务成功、消息丢失”。</p>
 */
@Data
public class OutboxMessage {

    private Long id;

    /** 目标 topic。 */
    private String topic;

    /** 分区键，可为空；相同 key 的消息按 id 升序投递。 */
    private String msgKey;

    /** 消息体 JSON。 */
    private String payload;

    /** PENDING / SENDING / SENT / FAILED。 */
    private String status;

    private Integer retryCount;

    private LocalDateTime nextRetryAt;

    private String lastError;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private LocalDateTime sentAt;
}
