package com.tongji.outbox;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Outbox 投递配置。
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "outbox")
public class OutboxProperties {

    /** 总开关。关闭后只写 Outbox、不投递（本地调试可临时关掉）。 */
    private boolean enabled = true;

    /** 单批最多投递条数。 */
    private int batchSize = 100;

    /** 最大重试次数，超过后转 FAILED，等待人工重投。 */
    private int maxRetry = 8;

    /** 退避基数（秒）：第 n 次失败等待 base * 2^n，上限 retryMaxSeconds。 */
    private long retryBaseSeconds = 2L;

    /** 退避上限（秒）。 */
    private long retryMaxSeconds = 60L;

    /** SENDING 状态超过该秒数视为进程崩溃遗留，自动放回 PENDING。 */
    private int staleSeconds = 60;

    /** SENT 记录保留天数，超期由清理任务分批删除。 */
    private int retentionDays = 7;

    /** 每批删除条数，避免一次 DELETE 锁表太久。 */
    private int cleanupBatch = 1000;
}
