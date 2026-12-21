package com.tongji.learning.api;

import com.tongji.auth.token.JwtService;
import com.tongji.knowpost.api.dto.FeedPageResponse;
import com.tongji.learning.service.LearningService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 学习列表接口。
 *
 * <p>全部接口都需要登录（走 SecurityConfig 的 anyRequest().authenticated() 默认策略），
 * 因为学习列表是用户私有数据。</p>
 */
@RestController
@RequestMapping("/api/v1/learning")
@Validated
@RequiredArgsConstructor
public class LearningController {

    private final LearningService learningService;
    private final JwtService jwtService;

    /**
     * 加入学习列表。
     *
     * @param postId 知文 ID
     * @return changed 表示本次是否真的新增（重复加入返回 false，接口仍是 200，天然幂等）
     */
    @PostMapping("/{postId}")
    public Map<String, Object> add(@PathVariable("postId") long postId,
                                   @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        boolean changed = learningService.add(userId, postId);
        return Map.of("postId", String.valueOf(postId), "learning", true, "changed", changed);
    }

    /**
     * 移出学习列表。
     *
     * @param postId 知文 ID
     */
    @DeleteMapping("/{postId}")
    public Map<String, Object> remove(@PathVariable("postId") long postId,
                                      @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        boolean changed = learningService.remove(userId, postId);
        return Map.of("postId", String.valueOf(postId), "learning", false, "changed", changed);
    }

    /**
     * 查询某篇知文是否已在学习列表中（用于按钮初始状态）。
     *
     * @param postId 知文 ID
     */
    @GetMapping("/status")
    public Map<String, Object> status(@RequestParam("postId") long postId,
                                      @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        return Map.of("postId", String.valueOf(postId), "learning", learningService.contains(userId, postId));
    }

    /**
     * 分页查询我的学习列表，返回结构与首页 Feed 一致。
     */
    @GetMapping
    public FeedPageResponse list(@RequestParam(value = "page", defaultValue = "1") int page,
                                 @RequestParam(value = "size", defaultValue = "20") int size,
                                 @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        return learningService.list(userId, page, size);
    }

    /**
     * 学习列表条数。
     */
    @GetMapping("/count")
    public Map<String, Object> count(@AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        return Map.of("count", learningService.count(userId));
    }
}
