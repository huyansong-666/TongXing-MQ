package com.tongji.rank;

import com.tongji.rank.service.RankingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 热度榜定时衰减。
 *
 * <p>默认每小时整点执行一次。频率与系数是一对权衡：
 * 衰减太慢则老内容霸榜，太快则榜单只有刚发布的几条。当前 0.9/小时，
 * 大约 7 小时后热度减半，符合社区“日级热点”的定位。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RankingScheduler {

    private final RankingService rankingService;

    @Scheduled(cron = "${rank.decay-cron:0 0 * * * *}")
    public void decay() {
        try {
            rankingService.decay();
        } catch (Exception e) {
            log.warn("热度榜衰减任务异常: {}", e.getMessage());
        }
    }
}
