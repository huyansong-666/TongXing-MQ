package com.tongji.learning.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.common.exception.BusinessException;
import com.tongji.common.exception.ErrorCode;
import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.api.dto.FeedItemResponse;
import com.tongji.knowpost.api.dto.FeedPageResponse;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPost;
import com.tongji.knowpost.model.KnowPostFeedRow;
import com.tongji.learning.mapper.LearningMapper;
import com.tongji.learning.service.LearningService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 学习列表服务实现。
 *
 * <p>没有做 Redis 缓存：学习列表是「用户私有 + 低频读取 + 要求即时一致」的场景，
 * 加缓存的收益很小，反而要处理加入/移出时的失效问题，得不偿失。
 * 首页 Feed 那种「公开 + 高频读」的场景才值得上多级缓存。</p>
 */
@Service
@RequiredArgsConstructor
public class LearningServiceImpl implements LearningService {

    private final LearningMapper learningMapper;
    private final KnowPostMapper knowPostMapper;
    private final CounterService counterService;
    private final ObjectMapper objectMapper;

    @Override
    public boolean add(long userId, long postId) {
        // 先校验知文存在且已发布，避免把草稿或已删除的内容加进学习列表
        KnowPost post = knowPostMapper.findById(postId);
        if (post == null || !"published".equalsIgnoreCase(post.getStatus())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "知文不存在或未发布");
        }
        return learningMapper.insertLearning(userId, postId) > 0;
    }

    @Override
    public boolean remove(long userId, long postId) {
        return learningMapper.deleteLearning(userId, postId) > 0;
    }

    @Override
    public boolean contains(long userId, long postId) {
        return learningMapper.existsLearning(userId, postId) > 0;
    }

    @Override
    public long count(long userId) {
        return learningMapper.countByUser(userId);
    }

    @Override
    public FeedPageResponse list(long userId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 50);
        int safePage = Math.max(page, 1);
        int offset = (safePage - 1) * safeSize;

        // 多取一条用来判断是否还有下一页
        List<KnowPostFeedRow> rows = learningMapper.listByUser(userId, safeSize + 1, offset);
        boolean hasMore = rows.size() > safeSize;
        if (hasMore) {
            rows = rows.subList(0, safeSize);
        }

        List<FeedItemResponse> items = mapRows(rows, userId);
        return new FeedPageResponse(items, safePage, safeSize, hasMore);
    }

    /**
     * 把数据库行转换成与首页 Feed 完全一致的条目结构，前端可以直接复用卡片组件。
     */
    private List<FeedItemResponse> mapRows(List<KnowPostFeedRow> rows, long userId) {
        List<FeedItemResponse> items = new ArrayList<>(rows.size());

        for (KnowPostFeedRow r : rows) {
            List<String> tags = parseStringArray(r.getTags());
            List<String> imgs = parseStringArray(r.getImgUrls());
            String cover = imgs.isEmpty() ? null : imgs.getFirst();
            String idStr = String.valueOf(r.getId());

            Map<String, Long> counts = counterService.getCounts("knowpost", idStr, List.of("like", "fav"));

            items.add(new FeedItemResponse(
                    idStr,
                    r.getTitle(),
                    r.getDescription(),
                    cover,
                    tags,
                    r.getAuthorAvatar(),
                    r.getAuthorNickname(),
                    r.getAuthorTagJson(),
                    counts.getOrDefault("like", 0L),
                    counts.getOrDefault("fav", 0L),
                    counterService.isLiked("knowpost", idStr, userId),
                    counterService.isFaved("knowpost", idStr, userId),
                    r.getIsTop()
            ));
        }
        return items;
    }

    private List<String> parseStringArray(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
