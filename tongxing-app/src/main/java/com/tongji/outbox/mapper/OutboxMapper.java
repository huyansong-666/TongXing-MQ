package com.tongji.outbox.mapper;

import com.tongji.outbox.model.OutboxMessage;
import com.tongji.outbox.model.OutboxStats;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OutboxMapper {

    int insert(OutboxMessage message);

    /**
     * 取一批可投递消息。
     *
     * <p>{@code NOT EXISTS} 子查询保证同一个 msgKey 上，只要还有更早的
     * PENDING/SENDING 消息，后面的消息就不会被提前投递——这是“同 key 有序”的实现。
     * 无 key（NULL）的消息不参与该约束。</p>
     */
    List<OutboxMessage> selectPending(@Param("limit") int limit);

    /** 抢占一条消息：PENDING -> SENDING，返回 1 表示抢到。 */
    int claim(@Param("id") long id, @Param("token") String token);

    int markSent(@Param("id") long id, @Param("token") String token);

    /**
     * 投递失败：重试次数 +1，未达上限回到 PENDING，达到上限转 FAILED。
     */
    int markRetry(@Param("id") long id, @Param("token") String token,
                  @Param("nextRetryAt") LocalDateTime nextRetryAt,
                  @Param("lastError") String lastError,
                  @Param("maxRetry") int maxRetry);

    /** 进程崩溃恢复：把长时间停留在 SENDING 的消息放回 PENDING。 */
    int recoverStale(@Param("seconds") int seconds);

    OutboxStats stats();

    int resetFailed(@Param("id") long id);

    /** 分批删除过期的 SENT 记录，返回本批删除行数。 */
    int deleteSentBefore(@Param("days") int days, @Param("limit") int limit);
}
