package com.tongji.category.api.dto;

import java.time.Instant;
import java.util.List;

/**
 * 分类下的知文卡片。
 */
public record CategoryPostResponse(
        String postId,
        String title,
        String description,
        String coverImage,
        String authorNickname,
        String authorAvatar,
        Integer commentCount,
        Instant publishTime) {

    /**
     * 分类知文分页。
     */
    public record Page(List<CategoryPostResponse> items, int page, int size, long total, boolean hasMore) {
    }
}
