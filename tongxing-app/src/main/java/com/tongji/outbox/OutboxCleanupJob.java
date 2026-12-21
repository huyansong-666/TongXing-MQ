package com.tongji.outbox;

import com.tongji.outbox.mapper.OutboxMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 历史数据清理。
 *
 * <p>Outbox 只增不减会带来两个问题：表越来越大、`stats()` 的全表聚合越来越慢。
 * SENT 记录已经完成使命，保留一段时间用于排查后就可以删除。
 * 删除按批进行，避免一条大 DELETE 长时间持锁影响 Relay 的 claim/update。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxCleanupJob {

    private static final int MAX_BATCHES_PER_RUN = 10;

    private final OutboxMapper outboxMapper;
    private final OutboxProperties properties;

    /** 每天凌晨 3:17 执行，避开整点的排行榜衰减。 */
    @Scheduled(cron = "${outbox.cleanup-cron:0 17 3 * * *}")
    public void cleanup() {
        int total = 0;
        try {
            for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
                int deleted = outboxMapper.deleteSentBefore(
                        properties.getRetentionDays(), properties.getCleanupBatch());
                total += deleted;
                if (deleted < properties.getCleanupBatch()) {
                    break;
                }
            }
            if (total > 0) {
                log.info("Outbox 清理完成: 删除 {} 条超过 {} 天的 SENT 记录",
                        total, properties.getRetentionDays());
            }
        } catch (Exception e) {
            log.warn("Outbox 清理失败: {}", e.getMessage());
        }
    }
}
