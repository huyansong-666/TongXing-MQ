package com.minimq.client;

import com.minimq.client.http.HttpClientWrapper;
import com.minimq.common.constant.MQConstants;
import com.minimq.common.protocol.BrokerStats;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.common.protocol.GroupOffsetInfo;
import com.minimq.common.protocol.HealthInfo;
import com.minimq.common.protocol.MessageVO;
import com.minimq.common.protocol.ProduceResponse;
import com.minimq.common.protocol.RequeueRequest;
import com.minimq.common.protocol.TopicInfo;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理客户端：Topic 管理、消息检索、消费位点、死信重投、Broker 统计。
 * 管控平台与压测工具都通过它访问 Broker。
 */
public class MiniMQAdminClient implements AutoCloseable {

    private final HttpClientWrapper http;

    public MiniMQAdminClient(MiniMQClientConfig config) {
        this.http = new HttpClientWrapper(config.brokerUrl, config.connectTimeoutMs,
                config.requestTimeoutMs, config.retryTimes, config.retryBackoffMs);
    }

    public HealthInfo health() {
        return http.get(MQConstants.API_V1 + "/health", Map.of(), HealthInfo.class);
    }

    public TopicInfo createTopic(CreateTopicRequest request) {
        return http.post(MQConstants.API_V1 + "/topics", request, TopicInfo.class);
    }

    public List<TopicInfo> listTopics() {
        return http.getList(MQConstants.API_V1 + "/topics", Map.of(), TopicInfo.class);
    }

    public TopicInfo getTopic(String topic) {
        return http.get(MQConstants.API_V1 + "/topics/" + encodePath(topic), Map.of(), TopicInfo.class);
    }

    public void deleteTopic(String topic) {
        http.delete(MQConstants.API_V1 + "/topics/" + encodePath(topic));
    }

    private String encodePath(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8);
    }

    public BrokerStats stats() {
        return http.get(MQConstants.API_V1 + "/stats", Map.of(), BrokerStats.class);
    }

    public MessageVO getMessage(String topic, int queueId, long offset) {
        Map<String, String> query = new HashMap<>();
        query.put("topic", topic);
        query.put("queueId", String.valueOf(queueId));
        query.put("offset", String.valueOf(offset));
        return http.get(MQConstants.API_V1 + "/messages", query, MessageVO.class);
    }

    public List<MessageVO> searchMessages(String topic, String key, Long timestamp, int limit) {
        Map<String, String> query = new HashMap<>();
        query.put("topic", topic);
        if (key != null && !key.isBlank()) {
            query.put("key", key);
        }
        if (timestamp != null && timestamp > 0) {
            query.put("timestamp", String.valueOf(timestamp));
        }
        query.put("limit", String.valueOf(limit));
        return http.getList(MQConstants.API_V1 + "/messages/search", query, MessageVO.class);
    }

    /** 查询某个业务 Topic 对应的死信消息 */
    public List<MessageVO> listDeadLetterMessages(String sourceTopic, int limit) {
        Map<String, String> query = new HashMap<>();
        query.put("topic", sourceTopic);
        query.put("limit", String.valueOf(limit));
        return http.getList(MQConstants.API_V1 + "/messages/dlq", query, MessageVO.class);
    }

    public List<GroupOffsetInfo> listOffsets(String group, String topic) {
        Map<String, String> query = new HashMap<>();
        query.put("group", group);
        query.put("topic", topic);
        return http.getList(MQConstants.API_V1 + "/offsets", query, GroupOffsetInfo.class);
    }

    /** 死信重投：把死信中某条消息重新投回原 Topic */
    public ProduceResponse requeue(RequeueRequest request) {
        return http.post(MQConstants.API_V1 + "/dlq/requeue", request, ProduceResponse.class);
    }

    @Override
    public void close() {
        http.close();
    }
}
