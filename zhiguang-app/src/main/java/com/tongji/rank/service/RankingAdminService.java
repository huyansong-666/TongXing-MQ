package com.tongji.rank.service;

import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostFeedRow;
import com.tongji.rank.RankProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 热度榜重建：从 MySQL（评论数）+ Redis 计数快照（点赞/收藏）重新计算榜单。
 *
 * <p>为什么要单独一个类：重建依赖 {@link CounterService}，
 * 而点赞写路径又依赖 {@link RankingService} 加热度。放在同一个类里会形成循环依赖。
 * 把“写路径”和“运维重建”拆开，依赖方向就变成单向。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RankingAdminService {

    private final RankingService rankingService;
    private final KnowPostMapper knowPostMapper;
    private final CounterService counterService;
    private final RankProperties properties;

    /**
     * 重建最近 N 天的公开已发布知文榜单。
     *
     * @param days  回溯天数（1~90）
     * @param limit 最多处理条数（1~5000）
     * @return 写入的成员数
     */
    public int rebuild(int days, int limit) {
        int safeDays = Math.min(Math.max(1, days), 90);
        int safeLimit = Math.min(Math.max(1, limit), 5000);

        List<Long> ids = knowPostMapper.listRecentPublishedIds(safeDays, safeLimit);
        if (ids == null || ids.isEmpty()) {
            log.info("热度榜重建：最近 {} 天没有可上榜的知文", safeDays);
            return 0;
        }

        List<KnowPostFeedRow> rows = knowPostMapper.listFeedByIds(ids);
        List<String> idStrings = ids.stream().map(String::valueOf).toList();
        Map<String, Map<String, Long>> counts = counterService.getCountsBatch(
                "knowpost", idStrings, List.of("like", "fav"));

        Map<String, Double> scores = new LinkedHashMap<>();
        for (KnowPostFeedRow row : rows) {
            String id = String.valueOf(row.getId());
            Map<String, Long> c = counts.getOrDefault(id, Map.of());
            long like = c.getOrDefault("like", 0L);
            long fav = c.getOrDefault("fav", 0L);
            long comment = row.getCommentCount() == null ? 0L : row.getCommentCount();
            double score = like * properties.getLikeWeight()
                    + fav * properties.getFavWeight()
                    + comment * properties.getCommentWeight();
            if (score > 0) {
                scores.put(id, score);
            }
        }

        int written = rankingService.replaceAll(scores);
        log.info("热度榜重建完成: candidates={}, written={}", rows.size(), written);
        return written;
    }
}
