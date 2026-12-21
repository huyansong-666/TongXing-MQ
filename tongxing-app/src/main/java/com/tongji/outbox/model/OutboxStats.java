package com.tongji.outbox.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Outbox 运行状态快照，用于监控积压与失败。
 */
@Data
public class OutboxStats {

    private Long pending;
    private Long sending;
    private Long sent;
    private Long failed;

    /** 最早一条待投递消息的创建时间；没有积压时为 null。 */
    private LocalDateTime oldestPendingAt;
}
