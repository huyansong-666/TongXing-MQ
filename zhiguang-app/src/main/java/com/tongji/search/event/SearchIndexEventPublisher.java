package com.tongji.search.event;

import com.tongji.common.event.bus.MiniMQEventProperties;
import com.tongji.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 搜索索引事件投递器。
 *
 * <p>知文元数据变更 / 发布 / 删除发生在数据库事务内，而 ES 索引更新是外部调用。
 * 这里用同步 {@link EventListener} 在同一个事务里写 Outbox，保证
 * “MySQL 里有的知文，最终一定会被索引；MySQL 里没有的，不会留下幽灵索引”。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SearchIndexEventPublisher {

    private final OutboxService outboxService;
    private final MiniMQEventProperties properties;

    @EventListener
    public void onSearchIndexEvent(SearchIndexEvent event) {
        // 以知文 ID 作为分区键，保证同一篇知文的 upsert/delete 有序
        outboxService.append(properties.getSearchIndexTopic(), String.valueOf(event.id()), event);
        log.debug("Search index event appended to outbox: op={} id={}", event.op(), event.id());
    }
}
