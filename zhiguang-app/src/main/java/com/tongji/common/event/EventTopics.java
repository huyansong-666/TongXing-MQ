package com.tongji.common.event;

/**
 * 事件主题常量集中定义。
 *
 * <p>约定：所有跨模块的异步事件都通过 MiniMQ 传递，主题名统一在此维护，避免散落在各处。
 * 这里的常量同时被「建 Topic」「生产」「消费」三处使用（见 {@code MiniMQEventProperties}），
 * 保证只有一个来源。</p>
 */
public final class EventTopics {

    /** 用户关系事件：关注 / 取消关注。 */
    public static final String RELATION_EVENTS = "relation-events";

    /** 搜索索引事件：知文元数据变更 / 发布 / 删除，用于驱动 ES 索引更新。 */
    public static final String SEARCH_INDEX_EVENTS = "search-index-events";

    /** 通知事件：关注 / 点赞 / 评论，由通知消费者落库。 */
    public static final String NOTIFICATION_EVENTS = "notification-events";

    private EventTopics() {
    }
}
