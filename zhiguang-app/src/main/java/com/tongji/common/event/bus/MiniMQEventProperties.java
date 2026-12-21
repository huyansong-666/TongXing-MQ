package com.tongji.common.event.bus;

import com.tongji.common.event.EventTopics;
import com.tongji.counter.event.CounterTopics;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MiniMQ 事件总线配置。
 *
 * <p>配置前缀 {@code minimq.*}，topic / consumer group 的默认值直接取常量，
 * 保证「常量 = 建 Topic 用的名字 = 生产用的名字 = 消费用的名字」只有一份来源，
 * 需要改名字时在 application.yml 里覆盖即可。</p>
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "minimq")
public class MiniMQEventProperties {

    /** 总开关：关闭后不建 Topic、不起消费者，事件只写日志（本地只调 HTTP 接口时有用）。 */
    private boolean enabled = true;

    /** Broker HTTP 地址（broker 是独立进程，不是内嵌的）。 */
    private String brokerUrl = "http://127.0.0.1:18700";

    /** 每个 Topic 的队列数：同 key 落同一队列，4 队列 = 最多 4 个并发消费线程。 */
    private int queueCount = 4;

    /** 单次拉取最大条数。 */
    private int pollSize = 16;

    /** 长轮询挂起时长（毫秒）。 */
    private long longPollMs = 1000L;

    /** Broker 不可用时的重试间隔（毫秒），启动阶段使用。 */
    private long bootstrapRetryMs = 3000L;

    // ------------------------------------------------------------------ topics

    /** 关注 / 取关事件。 */
    private String relationTopic = EventTopics.RELATION_EVENTS;

    /** 知文索引 upsert / delete 事件。 */
    private String searchIndexTopic = EventTopics.SEARCH_INDEX_EVENTS;

    /** 点赞 / 收藏计数增量事件。 */
    private String counterTopic = CounterTopics.EVENTS;

    /** 关注 / 点赞 / 评论通知事件。 */
    private String notificationTopic = EventTopics.NOTIFICATION_EVENTS;

    // ---------------------------------------------------------- consumer groups

    /** 关系事件消费组。 */
    private String relationGroup = "relation-consumer";

    /** 搜索索引事件消费组。 */
    private String searchIndexGroup = "search-index-consumer";

    /** 计数聚合消费组。 */
    private String counterGroup = "counter-agg";

    /** 通知消费组。 */
    private String notificationGroup = "notification-consumer";
}
