package com.tongji.notification.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 通知列表视图（联表带出触发者昵称与头像）。
 */
@Data
public class NotificationView {

    private Long id;
    private String type;
    private Long actorId;
    private String actorNickname;
    private String actorAvatar;
    private String targetType;
    private Long targetId;
    private String content;
    private Boolean isRead;
    private LocalDateTime createdAt;
}
