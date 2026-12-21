package com.tongji.rank.api.dto;

/**
 * 热度榜条目。
 *
 * @param rank          名次，从 1 开始
 * @param postId        知文 ID
 * @param title         标题
 * @param description   摘要
 * @param coverImage    封面图（imgUrls 第一张）
 * @param authorNickname 作者昵称
 * @param authorAvatar  作者头像
 * @param commentCount  评论数
 * @param heat          当前热度分
 */
public record RankItemResponse(
        int rank,
        String postId,
        String title,
        String description,
        String coverImage,
        String authorNickname,
        String authorAvatar,
        Integer commentCount,
        double heat) {
}
