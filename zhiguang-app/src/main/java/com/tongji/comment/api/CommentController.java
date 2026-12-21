package com.tongji.comment.api;

import com.tongji.auth.token.JwtService;
import com.tongji.comment.api.dto.CommentCreateRequest;
import com.tongji.comment.api.dto.CommentPageResponse;
import com.tongji.comment.service.CommentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 评论接口。
 */
@RestController
@RequiredArgsConstructor
public class CommentController {

    private final CommentService commentService;
    private final JwtService jwtService;

    /**
     * 发表评论或回复。
     */
    @PostMapping("/api/v1/knowposts/{postId}/comments")
    public ResponseEntity<Map<String, Object>> create(@PathVariable("postId") long postId,
                                                      @Valid @RequestBody CommentCreateRequest request,
                                                      @AuthenticationPrincipal Jwt jwt) {
        long userId = jwtService.extractUserId(jwt);
        long id = commentService.create(userId, postId, request);
        return ResponseEntity.ok(Map.of("id", String.valueOf(id)));
    }

    /**
     * 顶级评论分页（公开）。
     */
    @GetMapping("/api/v1/knowposts/{postId}/comments")
    public CommentPageResponse list(@PathVariable("postId") long postId,
                                    @RequestParam(value = "page", defaultValue = "1") int page,
                                    @RequestParam(value = "size", defaultValue = "20") int size) {
        return commentService.listTopLevel(postId, page, size);
    }

    /**
     * 某个顶级评论下的回复分页（公开）。
     */
    @GetMapping("/api/v1/comments/{commentId}/replies")
    public CommentPageResponse replies(@PathVariable("commentId") long commentId,
                                       @RequestParam(value = "page", defaultValue = "1") int page,
                                       @RequestParam(value = "size", defaultValue = "20") int size) {
        return commentService.listReplies(commentId, page, size);
    }

    /**
     * 删除评论（作者或楼主）。
     */
    @DeleteMapping("/api/v1/comments/{commentId}")
    public ResponseEntity<Void> delete(@PathVariable("commentId") long commentId,
                                       @AuthenticationPrincipal Jwt jwt) {
        commentService.delete(jwtService.extractUserId(jwt), commentId);
        return ResponseEntity.noContent().build();
    }
}
