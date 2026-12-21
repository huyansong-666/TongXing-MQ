package com.tongji.notification.api.dto;

import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 标记通知已读请求：ids 为空且 all=true 时表示全部已读。
 */
public record NotificationReadRequest(
        @Size(max = 100, message = "一次最多标记 100 条") List<Long> ids,
        Boolean all) {
}
