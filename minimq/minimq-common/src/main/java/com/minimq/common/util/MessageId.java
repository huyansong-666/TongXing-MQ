package com.minimq.common.util;

import com.minimq.common.constant.MQConstants;

/**
 * 全局唯一消息 ID：topic:queueId:offset。
 * 同一 (topic, queue, offset) 三元组在 Broker 内唯一，天然适合作为幂等键。
 */
public final class MessageId {

    private MessageId() {
    }

    public static String of(String topic, int queueId, long offset) {
        return topic + ":" + queueId + ":" + offset;
    }

    public static String scheduledId(String topic) {
        return topic + ":scheduled:" + java.util.UUID.randomUUID();
    }

    public static boolean isDeadLetterTopic(String topic) {
        return topic != null && topic.startsWith(MQConstants.DLQ_TOPIC_PREFIX);
    }

    public static String toDeadLetterTopic(String sourceTopic) {
        return MQConstants.DLQ_TOPIC_PREFIX + sourceTopic;
    }

    public static String sourceTopicOfDeadLetter(String dlqTopic) {
        if (!isDeadLetterTopic(dlqTopic)) {
            throw new IllegalArgumentException("not a dead letter topic: " + dlqTopic);
        }
        return dlqTopic.substring(MQConstants.DLQ_TOPIC_PREFIX.length());
    }
}
