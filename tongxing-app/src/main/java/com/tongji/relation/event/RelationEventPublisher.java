package com.tongji.relation.event;

import com.tongji.common.event.bus.MiniMQEventProperties;
import com.tongji.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 关系事件投递器：把 {@link RelationEvent} 写入 Outbox。
 *
 * <p>为什么不是事务提交后直接发 MQ：</p>
 * <p>关注动作既要写 following 表，又要通知下游维护粉丝表、缓存和计数。
 * 如果事务提交后才发消息，此时进程崩溃 / broker 不可用 / 网络超时，
 * 业务数据已经提交而消息永久丢失，粉丝表就永远少一条。</p>
 *
 * <p>现在的做法是 {@link EventListener} 同步执行，在<b>业务事务内</b>往
 * {@code outbox_message} 插一行。事务提交则消息一定在，事务回滚则消息一定不在；
 * 真正的网络投递交给 {@code OutboxRelay} 异步完成。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RelationEventPublisher {

    private final OutboxService outboxService;
    private final MiniMQEventProperties properties;

    /**
     * 在业务事务内写入 Outbox。
     *
     * @param event 关系事件
     */
    @EventListener
    public void onRelationEvent(RelationEvent event) {
        // 以「关注方:被关注方」作为分区键，保证同一对用户的事件严格有序
        String key = event.fromUserId() + ":" + event.toUserId();
        outboxService.append(properties.getRelationTopic(), key, event);
        log.debug("Relation event appended to outbox: type={} from={} to={}",
                event.type(), event.fromUserId(), event.toUserId());
    }
}
