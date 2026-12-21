package com.tongji.learning.service;

import com.tongji.knowpost.api.dto.FeedPageResponse;

/**
 * 学习列表服务。
 *
 * <p>把首页看到的知文加入自己的学习列表，并在「我的学习」页面集中查看。
 * 与点赞 / 收藏相互独立：点赞表达认可，收藏表达留存，加入学习表示「我打算认真学这篇」。</p>
 */
public interface LearningService {

    /**
     * 加入学习列表。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return true 表示本次新加入，false 表示之前已加入
     */
    boolean add(long userId, long postId);

    /**
     * 移出学习列表。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return true 表示确实移除了
     */
    boolean remove(long userId, long postId);

    /**
     * 查询某篇知文是否已在当前用户的学习列表中。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return 是否已加入
     */
    boolean contains(long userId, long postId);

    /**
     * 分页查询当前用户的学习列表。
     *
     * @param userId 用户 ID
     * @param page   页码（1 起）
     * @param size   每页条数
     * @return 分页结果，结构与首页 Feed 一致
     */
    FeedPageResponse list(long userId, int page, int size);

    /**
     * 统计当前用户学习列表条数。
     *
     * @param userId 用户 ID
     * @return 条数
     */
    long count(long userId);
}
