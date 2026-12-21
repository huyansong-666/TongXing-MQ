package com.tongji.rank;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 热度榜配置。
 *
 * <p>权重不是拍脑袋的“越大越好”，而是按行为成本排序：
 * 评论（8）需要组织语言，成本最高；收藏（5）代表“以后还要看”；点赞（3）成本最低。
 * 这三个数写在配置里，便于按真实数据调整，而不是散落在代码里。</p>
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "rank")
public class RankProperties {

    /** 全局热度榜 ZSet key。 */
    private String key = "rank:post:hot";

    private double likeWeight = 3.0;
    private double favWeight = 5.0;
    private double commentWeight = 8.0;

    /** 每次衰减保留的乘数，越接近 1 衰减越慢。 */
    private double decayFactor = 0.9;

    /** 低于该分数的成员直接移出榜单。 */
    private double minScore = 0.5;

    /** 每次衰减只处理得分最高的 N 个，避免 ZSet 无限增长时全量遍历。 */
    private int decayTopN = 1000;
}
