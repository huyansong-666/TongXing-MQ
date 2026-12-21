package com.tongji.comment.service;

import com.tongji.comment.api.dto.CommentCreateRequest;
import com.tongji.comment.api.dto.CommentPageResponse;
import com.tongji.comment.api.dto.CommentResponse;
import com.tongji.comment.event.CommentCreatedEvent;
import com.tongji.comment.mapper.CommentMapper;
import com.tongji.comment.model.Comment;
import com.tongji.comment.model.CommentView;
import com.tongji.common.exception.BusinessException;
import com.tongji.common.exception.ErrorCode;
import com.tongji.knowpost.id.SnowflakeIdGenerator;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.notification.event.NotificationEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论服务。
 *
 * <p>一致性要点：</p>
 * <ul>
 *   <li>评论行、帖子 comment_count、顶级评论 reply_count 在同一个本地事务内变更；</li>
 *   <li>通知事件写入 Outbox，与上述变更同事务提交；</li>
 *   <li>热度加分通过事务提交后的本地事件触发，避免事务回滚后热度虚高。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommentService {

    private final CommentMapper commentMapper;
    private final KnowPostMapper knowPostMapper;
    private final SnowflakeIdGenerator idGenerator;
    private final NotificationEventPublisher notificationEventPublisher;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 发表评论或回复。
     */
    @Transactional
    public long create(long userId, long postId, CommentCreateRequest request) {
        Long ownerId = knowPostMapper.findOwnerId(postId);
        if (ownerId == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "知文不存在或已删除");
        }

        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "评论内容不能为空");
        }

        long parentId = request.parentId() == null ? 0L : request.parentId();
        long rootId = 0L;
        Long replyToUserId = null;

        if (parentId > 0) {
            Comment parent = commentMapper.findById(parentId);
            if (parent == null || !"visible".equals(parent.getStatus()) || parent.getPostId() != postId) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "被回复的评论不存在");
            }
            // 只支持两级：回复“回复”时仍挂到同一个顶级评论下
            rootId = parent.getRootId() == 0 ? parent.getId() : parent.getRootId();
            replyToUserId = parent.getUserId();
            commentMapper.incrementReplyCount(rootId, 1);
        }

        long id = idGenerator.nextId();
        Comment comment = new Comment();
        comment.setId(id);
        comment.setPostId(postId);
        comment.setUserId(userId);
        comment.setParentId(parentId);
        comment.setRootId(rootId);
        comment.setReplyToUserId(replyToUserId);
        comment.setContent(content);
        comment.setStatus("visible");
        comment.setReplyCount(0);
        comment.setCreatedAt(LocalDateTime.now());
        commentMapper.insert(comment);

        knowPostMapper.incrementCommentCount(postId, 1);

        // 通知：回复优先通知被回复者，顶级评论通知楼主；自己操作自己时 publisher 内部会跳过
        long recipientId = replyToUserId != null ? replyToUserId : ownerId;
        notificationEventPublisher.comment(postId, recipientId, userId, id, content, parentId > 0);

        // 热度在事务提交后加，避免回滚后热度虚高
        applicationEventPublisher.publishEvent(new CommentCreatedEvent(postId));

        return id;
    }

    /**
     * 顶级评论分页（时间倒序）。
     */
    @Transactional(readOnly = true)
    public CommentPageResponse listTopLevel(long postId, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        int offset = (safePage - 1) * safeSize;
        List<CommentView> rows = commentMapper.listTopLevel(postId, safeSize, offset);
        long total = commentMapper.countTopLevel(postId);
        return new CommentPageResponse(rows.stream().map(this::toResponse).toList(),
                safePage, safeSize, total, (long) offset + rows.size() < total);
    }

    /**
     * 某个顶级评论下的回复分页（时间正序）。
     */
    @Transactional(readOnly = true)
    public CommentPageResponse listReplies(long rootId, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        int offset = (safePage - 1) * safeSize;
        List<CommentView> rows = commentMapper.listReplies(rootId, safeSize, offset);
        long total = commentMapper.countReplies(rootId);
        return new CommentPageResponse(rows.stream().map(this::toResponse).toList(),
                safePage, safeSize, total, (long) offset + rows.size() < total);
    }

    /**
     * 删除评论：评论作者或知文作者可删。
     *
     * <p>删除顶级评论时级联软删其回复，并一次性扣减帖子评论数，
     * 避免出现“回复还挂着、计数已经减了”的不一致。</p>
     */
    @Transactional
    public void delete(long userId, long commentId) {
        Comment comment = commentMapper.findById(commentId);
        if (comment == null || !"visible".equals(comment.getStatus())) {
            return;
        }
        Long ownerId = knowPostMapper.findOwnerId(comment.getPostId());
        boolean isAuthor = comment.getUserId() != null && comment.getUserId() == userId;
        boolean isPostOwner = ownerId != null && ownerId == userId;
        if (!isAuthor && !isPostOwner) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "无权删除该评论");
        }

        int removed = 1;
        if (comment.getParentId() != null && comment.getParentId() > 0) {
            commentMapper.softDelete(commentId);
            commentMapper.incrementReplyCount(comment.getRootId(), -1);
        } else {
            commentMapper.softDelete(commentId);
            int replies = commentMapper.softDeleteReplies(commentId);
            commentMapper.resetReplyCount(commentId);
            removed += replies;
        }
        knowPostMapper.incrementCommentCount(comment.getPostId(), -removed);
    }

    private CommentResponse toResponse(CommentView row) {
        return new CommentResponse(
                String.valueOf(row.getId()),
                String.valueOf(row.getPostId()),
                String.valueOf(row.getUserId()),
                row.getNickname(),
                row.getAvatar(),
                row.getParentId() == null ? "0" : String.valueOf(row.getParentId()),
                row.getReplyToUserId() == null ? null : String.valueOf(row.getReplyToUserId()),
                row.getReplyToNickname(),
                row.getContent(),
                row.getReplyCount(),
                row.getCreatedAt());
    }
}
