package com.tongji.notification.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 通知实体（对应 notifications 表）。
 */
@Data
public class Notification {

    private Long id;

    private Long recipientId;

    private Long actorId;

    /** FOLLOW / LIKE / COMMENT / SYSTEM。 */
    private String type;

    /** POST / COMMENT / USER。 */
    private String targetType;

    private Long targetId;

    private String content;

    private String dedupKey;

    private Boolean isRead;

    private LocalDateTime createdAt;
}
