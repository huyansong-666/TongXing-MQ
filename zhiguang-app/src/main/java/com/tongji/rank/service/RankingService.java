package com.tongji.rank.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostFeedRow;
import com.tongji.rank.RankProperties;
import com.tongji.rank.api.dto.RankItemResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 帖子热度榜（Redis ZSet）。
 *
 * <p>为什么用 ZSet：排行榜需要“按分数排序 + 取 TopN + 单点加分”，
 * ZSet 的 ZINCRBY / ZREVRANGE 都是 O(logN)，天然匹配。</p>
 *
 * <p>为什么需要衰减：热度如果不衰减，历史爆款会永久占据榜首，
 * 新内容永远没有曝光。这里每小时对 TopN 乘一个衰减系数，低于阈值的直接移出。</p>
 *
 * <p>所有 Redis 异常都被吞掉：榜单是派生数据，不能因为 Redis 抖动
 * 让点赞/评论接口失败；最坏情况是榜单暂时不准，可由重建接口修复。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RankingService {

    private final StringRedisTemplate redis;
    private final KnowPostMapper knowPostMapper;
    private final RankProperties properties;
    private final ObjectMapper objectMapper;

    /**
     * 加热度。只在状态真正发生变化时调用。
     *
     * @param postId 知文 ID
     * @param metric like / fav / comment
     */
    public void addHeat(long postId, String metric) {
        double weight = weightOf(metric);
        if (weight <= 0) {
            return;
        }
        try {
            redis.opsForZSet().incrementScore(properties.getKey(), String.valueOf(postId), weight);
        } catch (Exception e) {
            log.warn("热度加分失败（不影响主业务）: post={}, metric={}, err={}", postId, metric, e.getMessage());
        }
    }

    /**
     * 取热度榜前 N 名。
     */
    public List<RankItemResponse> top(int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 100);
        Set<ZSetOperations.TypedTuple<String>> tuples;
        try {
            tuples = redis.opsForZSet().reverseRangeWithScores(properties.getKey(), 0, safeLimit - 1);
        } catch (Exception e) {
            log.warn("读取热度榜失败: {}", e.getMessage());
            return List.of();
        }
        if (tuples == null || tuples.isEmpty()) {
            return List.of();
        }

        List<Long> ids = new ArrayList<>(tuples.size());
        Map<Long, Double> heat = new LinkedHashMap<>();
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            if (tuple.getValue() == null || tuple.getScore() == null) {
                continue;
            }
            try {
                long id = Long.parseLong(tuple.getValue());
                ids.add(id);
                heat.put(id, tuple.getScore());
            } catch (NumberFormatException ignored) {
                // 脏成员直接跳过
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }

        List<KnowPostFeedRow> rows = knowPostMapper.listFeedByIds(ids);
        Map<Long, KnowPostFeedRow> byId = new LinkedHashMap<>();
        for (KnowPostFeedRow row : rows) {
            byId.put(row.getId(), row);
        }

        List<RankItemResponse> items = new ArrayList<>(ids.size());
        int rank = 1;
        for (Long id : ids) {
            KnowPostFeedRow row = byId.get(id);
            if (row == null) {
                // 帖子已删除/转为私有：不展示，但保留 ZSet 成员由衰减清理
                continue;
            }
            items.add(new RankItemResponse(
                    rank++,
                    String.valueOf(id),
                    row.getTitle(),
                    row.getDescription(),
                    firstImage(row.getImgUrls()),
                    row.getAuthorNickname(),
                    row.getAuthorAvatar(),
                    row.getCommentCount(),
                    heat.getOrDefault(id, 0.0)));
        }
        return items;
    }

    /**
     * 衰减：TopN 分数乘以衰减系数，清理低分成员。
     *
     * <p>用 pipeline 一次发送，避免 N 次 RTT；单次处理上限由 decayTopN 控制。</p>
     *
     * @return 实际处理的成员数
     */
    public int decay() {
        Set<ZSetOperations.TypedTuple<String>> tuples;
        try {
            tuples = redis.opsForZSet().reverseRangeWithScores(properties.getKey(), 0, properties.getDecayTopN() - 1);
        } catch (Exception e) {
            log.warn("热度衰减读取失败: {}", e.getMessage());
            return 0;
        }
        if (tuples == null || tuples.isEmpty()) {
            return 0;
        }

        List<ZSetOperations.TypedTuple<String>> decayed = new ArrayList<>(tuples.size());
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            if (tuple.getValue() == null || tuple.getScore() == null) {
                continue;
            }
            decayed.add(new org.springframework.data.redis.core.DefaultTypedTuple<>(tuple.getValue(),
                    tuple.getScore() * properties.getDecayFactor()));
        }

        try {
            redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
                for (ZSetOperations.TypedTuple<String> tuple : decayed) {
                    connection.zSetCommands().zAdd(properties.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                            tuple.getScore(), tuple.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                return null;
            });
            redis.opsForZSet().removeRangeByScore(properties.getKey(),
                    Double.NEGATIVE_INFINITY, properties.getMinScore());
        } catch (Exception e) {
            log.warn("热度衰减写入失败: {}", e.getMessage());
            return 0;
        }
        log.info("热度榜衰减完成: members={}, factor={}", decayed.size(), properties.getDecayFactor());
        return decayed.size();
    }

    /**
     * 用给定分数整体替换榜单（重建用）。
     *
     * <p>与现有分数取 max，而不是直接覆盖：点赞/收藏的计数快照是异步折叠的，
     * 重建时可能还没落盘；如果直接覆盖，会把刚发生的热度“改小”。
     * 重建的语义是“补齐缺失”，不是“把实时增量抹掉”。</p>
     */
    public int replaceAll(Map<String, Double> scores) {
        if (scores == null || scores.isEmpty()) {
            return 0;
        }
        try {
            Map<String, Double> merged = new LinkedHashMap<>(scores);
            Set<ZSetOperations.TypedTuple<String>> existing =
                    redis.opsForZSet().rangeWithScores(properties.getKey(), 0, -1);
            if (existing != null) {
                for (ZSetOperations.TypedTuple<String> tuple : existing) {
                    if (tuple.getValue() == null || tuple.getScore() == null) {
                        continue;
                    }
                    merged.merge(tuple.getValue(), tuple.getScore(), Math::max);
                }
            }

            redis.delete(properties.getKey());
            java.util.Set<ZSetOperations.TypedTuple<String>> tuples = new java.util.LinkedHashSet<>();
            merged.forEach((member, score) ->
                    tuples.add(new org.springframework.data.redis.core.DefaultTypedTuple<>(member, score)));
            redis.opsForZSet().add(properties.getKey(), tuples);
            return merged.size();
        } catch (Exception e) {
            log.warn("热度榜重建写入失败: {}", e.getMessage());
            return 0;
        }
    }

    private double weightOf(String metric) {
        return switch (metric) {
            case "like" -> properties.getLikeWeight();
            case "fav" -> properties.getFavWeight();
            case "comment" -> properties.getCommentWeight();
            default -> 0;
        };
    }

    private String firstImage(String imgUrlsJson) {
        if (imgUrlsJson == null || imgUrlsJson.isBlank()) {
            return null;
        }
        try {
            List<String> images = objectMapper.readValue(imgUrlsJson, new TypeReference<>() {
            });
            return images.isEmpty() ? null : images.get(0);
        } catch (Exception e) {
            return null;
        }
    }
}
