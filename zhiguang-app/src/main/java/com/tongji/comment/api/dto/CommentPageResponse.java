package com.tongji.comment.api.dto;

import java.util.List;

/**
 * 评论分页响应。
 */
public record CommentPageResponse(
        List<CommentResponse> items,
        int page,
        int size,
        long total,
        boolean hasMore) {
}
