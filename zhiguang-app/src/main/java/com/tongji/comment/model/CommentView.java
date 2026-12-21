package com.tongji.comment.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 评论列表视图（联表带出评论者与被回复者昵称）。
 */
@Data
public class CommentView {

    private Long id;
    private Long postId;
    private Long userId;
    private String nickname;
    private String avatar;
    private Long parentId;
    private Long rootId;
    private Long replyToUserId;
    private String replyToNickname;
    private String content;
    private Integer replyCount;
    private LocalDateTime createdAt;
}
