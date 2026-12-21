package com.tongji.comment.event;

/**
 * 评论创建成功事件（事务提交后用于加热度）。
 */
public record CommentCreatedEvent(long postId) {
}
