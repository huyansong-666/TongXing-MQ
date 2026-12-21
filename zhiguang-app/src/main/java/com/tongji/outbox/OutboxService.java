package com.tongji.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.outbox.mapper.OutboxMapper;
import com.tongji.outbox.model.OutboxMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Outbox 写入入口。
 *
 * <p><b>必须在业务事务内调用</b>：本方法没有自己的 {@code @Transactional}，
 * 默认加入调用方的事务。业务数据和 Outbox 记录要么一起提交，要么一起回滚，
 * 这是“不丢消息”的前提。</p>
 *
 * <p>反例：如果给这里加 {@code REQUIRES_NEW}，消息会在业务事务提交前独立提交，
 * 业务回滚时就会留下一条指向不存在数据的“幽灵消息”。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxService {

    private final OutboxMapper outboxMapper;
    private final ObjectMapper objectMapper;

    /**
     * 追加一条消息（对象序列化为 JSON）。
     *
     * @param topic   目标 topic
     * @param key     分区键，可为 null
     * @param payload 事件对象
     */
    public void append(String topic, String key, Object payload) {
        try {
            appendRaw(topic, key, objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException e) {
            // 序列化失败属于编码错误，应让业务事务回滚，而不是静默丢消息
            throw new IllegalStateException("Outbox 消息序列化失败: topic=" + topic, e);
        }
    }

    /**
     * 追加一条已序列化的消息。
     */
    public void appendRaw(String topic, String key, String payload) {
        OutboxMessage message = new OutboxMessage();
        message.setTopic(topic);
        message.setMsgKey(key);
        message.setPayload(payload);
        message.setStatus("PENDING");
        message.setRetryCount(0);
        outboxMapper.insert(message);
        if (log.isDebugEnabled()) {
            log.debug("Outbox 写入: id={}, topic={}, key={}", message.getId(), topic, key);
        }
    }
}
