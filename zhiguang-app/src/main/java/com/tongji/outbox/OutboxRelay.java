package com.tongji.outbox;

import com.tongji.common.event.bus.EventPublisher;
import com.tongji.outbox.mapper.OutboxMapper;
import com.tongji.outbox.model.OutboxMessage;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Outbox Relay：把本地消息表里的记录搬运到 MiniMQ。
 *
 * <p>语义是 <b>至少一次</b>：先 claim（PENDING → SENDING），发送成功才标记 SENT。
 * 如果发送成功但标记 SENT 之前进程崩溃，重启后这条消息会被重投——
 * 因此消费端仍然必须幂等，Outbox 解决的是“不丢”，不是“不重”。</p>
 *
 * <p>顺序性：单线程、按 id 升序投递；同一 msgKey 上只要有更早的 PENDING/SENDING
 * 消息，后面的消息不会被取出（见 mapper 的 NOT EXISTS）。</p>
 *
 * <p>故障处理：</p>
 * <ul>
 *   <li>Broker 不可达：消息留在 PENDING，按指数退避重试；连续失败 3 条就结束本批，
 *       避免 broker 挂掉时每 500ms 打满一批超时；</li>
 *   <li>进程崩溃：启动时把超过 {@code staleSeconds} 仍处于 SENDING 的记录放回 PENDING；</li>
 *   <li>反复失败：超过 {@code maxRetry} 转 FAILED，通过管理接口人工重投。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {

    private final OutboxMapper outboxMapper;
    private final EventPublisher eventPublisher;
    private final OutboxProperties properties;

    /** 启动时恢复上次进程崩溃遗留的 SENDING 记录。 */
    @PostConstruct
    public void recoverOnStartup() {
        try {
            int recovered = outboxMapper.recoverStale(properties.getStaleSeconds());
            if (recovered > 0) {
                log.warn("Outbox 崩溃恢复：{} 条 SENDING 消息已放回 PENDING", recovered);
            }
        } catch (Exception e) {
            log.warn("Outbox 启动恢复失败（表可能尚未创建）: {}", e.getMessage());
        }
    }

    /**
     * 定时触发入口。fixedDelay 保证上一轮结束后才进入下一轮，不会并发搬运。
     */
    @Scheduled(fixedDelayString = "${outbox.relay-interval-ms:500}")
    public void scheduledRelay() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            relayOnce();
        } catch (Exception e) {
            log.error("Outbox 投递轮次异常", e);
        }
    }

    /**
     * 执行一轮投递。
     *
     * @return 本轮成功投递的条数
     */
    public int relayOnce() {
        outboxMapper.recoverStale(properties.getStaleSeconds());
        List<OutboxMessage> batch = outboxMapper.selectPending(properties.getBatchSize());
        if (batch == null || batch.isEmpty()) {
            return 0;
        }

        int sent = 0;
        int consecutiveFailures = 0;
        for (OutboxMessage message : batch) {
            String token = java.util.UUID.randomUUID().toString();
            if (outboxMapper.claim(message.getId(), token) == 0) {
                // 被其他实例抢走（当前是单实例，留作扩展位）
                continue;
            }
            try {
                eventPublisher.sendStrict(message.getTopic(), message.getMsgKey(), message.getPayload());
                sent += outboxMapper.markSent(message.getId(), token);
                consecutiveFailures = 0;
            } catch (Exception e) {
                handleFailure(message, token, e);
                consecutiveFailures++;
                if (consecutiveFailures >= 3) {
                    log.warn("Outbox 连续 {} 条投递失败，结束本批（剩余消息下轮再试）", consecutiveFailures);
                    break;
                }
            }
        }
        if (sent > 0) {
            log.info("Outbox 本轮投递成功 {} 条", sent);
        }
        return sent;
    }

    private void handleFailure(OutboxMessage message, String token, Exception e) {
        int retry = message.getRetryCount() == null ? 0 : message.getRetryCount();
        long backoff = Math.min(properties.getRetryMaxSeconds(),
                properties.getRetryBaseSeconds() * (1L << Math.min(retry, 10)));
        String error = truncate(e.getMessage(), 500);
        outboxMapper.markRetry(message.getId(), token, LocalDateTime.now().plusSeconds(backoff), error,
                properties.getMaxRetry());
        boolean exhausted = retry + 1 >= properties.getMaxRetry();
        log.warn("Outbox 投递失败: id={}, topic={}, key={}, retry={}/{}, next={}s, exhausted={}, err={}",
                message.getId(), message.getTopic(), message.getMsgKey(),
                retry + 1, properties.getMaxRetry(), backoff, exhausted, error);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "unknown";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
