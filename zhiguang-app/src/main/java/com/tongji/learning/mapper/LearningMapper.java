package com.tongji.learning.mapper;

import com.tongji.knowpost.model.KnowPostFeedRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 学习列表数据访问层。
 *
 * <p>「学习」是独立于「点赞 / 收藏」的一层：用户可以把首页看到的知文加入自己的学习列表，
 * 之后在「我的学习」页面集中查看。用 (user_id, post_id) 唯一键保证重复加入不会产生脏数据。</p>
 */
@Mapper
public interface LearningMapper {

    /**
     * 加入学习。重复加入时忽略（依赖唯一键）。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return 影响行数，1 表示新加入，0 表示已存在
     */
    int insertLearning(@Param("userId") Long userId, @Param("postId") Long postId);

    /**
     * 移出学习列表。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return 影响行数
     */
    int deleteLearning(@Param("userId") Long userId, @Param("postId") Long postId);

    /**
     * 判断是否已加入学习。
     *
     * @param userId 用户 ID
     * @param postId 知文 ID
     * @return 存在返回 1，否则 0
     */
    int existsLearning(@Param("userId") Long userId, @Param("postId") Long postId);

    /**
     * 统计用户学习列表条数（只计仍处于已发布状态的知文）。
     *
     * @param userId 用户 ID
     * @return 条数
     */
    long countByUser(@Param("userId") Long userId);

    /**
     * 分页查询用户的学习列表，按加入时间倒序。
     * 返回结构与首页 Feed 一致，前端可以直接复用同一套卡片组件。
     *
     * @param userId 用户 ID
     * @param limit  每页条数
     * @param offset 偏移量
     * @return 知文行列表
     */
    List<KnowPostFeedRow> listByUser(@Param("userId") Long userId,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);
}
