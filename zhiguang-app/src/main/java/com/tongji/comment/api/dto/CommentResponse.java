package com.tongji.comment.api.dto;

import java.time.LocalDateTime;

/**
 * 评论响应。
 */
public record CommentResponse(
        String id,
        String postId,
        String userId,
        String nickname,
        String avatar,
        String parentId,
        String replyToUserId,
        String replyToNickname,
        String content,
        Integer replyCount,
        LocalDateTime createdAt) {
}
