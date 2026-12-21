package com.tongji.notification.api;

import com.tongji.auth.token.JwtService;
import com.tongji.notification.api.dto.NotificationReadRequest;
import com.tongji.notification.service.NotificationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 通知接口。
 */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;
    private final JwtService jwtService;

    /**
     * 分页查询当前用户的通知，默认只看全部。
     */
    @GetMapping
    public NotificationService.NotificationPage list(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @AuthenticationPrincipal Jwt jwt) {
        return notificationService.list(jwtService.extractUserId(jwt), page, size, unreadOnly);
    }

    @GetMapping("/unread-count")
    public Map<String, Long> unreadCount(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("count", notificationService.unreadCount(jwtService.extractUserId(jwt)));
    }

    /**
     * 标记已读：指定 ids，或 all=true 全部已读。
     */
    @PostMapping("/read")
    public ResponseEntity<Map<String, Object>> read(@Valid @RequestBody NotificationReadRequest request,
                                                    @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        int updated = Boolean.TRUE.equals(request.all())
                ? notificationService.markAllRead(userId)
                : notificationService.markRead(userId, request.ids());
        return ResponseEntity.ok(Map.of("updated", updated));
    }
}
