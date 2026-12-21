package com.tongji.outbox.api;

import com.tongji.outbox.mapper.OutboxMapper;
import com.tongji.outbox.model.OutboxStats;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Outbox 运维接口：观察积压、人工重投失败消息。
 *
 * <p>路径在 {@code /api/v1/admin/**} 下，Spring Security 默认要求登录；
 * 项目当前没有角色模型，生产环境应再加一层管理员校验。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/outbox")
@RequiredArgsConstructor
public class OutboxAdminController {

    private final OutboxMapper outboxMapper;

    @GetMapping("/stats")
    public OutboxStats stats() {
        return outboxMapper.stats();
    }

    /**
     * 把一条 FAILED 消息重置为 PENDING，下一轮 Relay 会重新投递。
     */
    @PostMapping("/{id}/retry")
    public ResponseEntity<Map<String, Object>> retry(@PathVariable("id") long id) {
        int updated = outboxMapper.resetFailed(id);
        return ResponseEntity.ok(Map.of("retried", updated == 1));
    }
}
