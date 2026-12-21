package com.tongji.rank.listener;

import com.tongji.comment.event.CommentCreatedEvent;
import com.tongji.rank.service.RankingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 评论成功提交后加热度。
 *
 * <p>用 {@code AFTER_COMMIT} 而不是同步执行：评论事务如果回滚，
 * 热度不应该被加；{@code fallbackExecution = true} 让单元测试等无事务场景也能触发。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CommentHeatListener {

    private final RankingService rankingService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCommentCreated(CommentCreatedEvent event) {
        try {
            rankingService.addHeat(event.postId(), "comment");
        } catch (Exception e) {
            log.warn("评论热度加分失败: post={}, err={}", event.postId(), e.getMessage());
        }
    }
}
