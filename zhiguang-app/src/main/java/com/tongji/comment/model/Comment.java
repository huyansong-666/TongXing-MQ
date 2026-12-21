package com.tongji.comment.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 评论实体（写入用）。
 */
@Data
public class Comment {

    private Long id;
    private Long postId;
    private Long userId;

    /** 0 表示顶级评论；回复时指向被回复的评论。 */
    private Long parentId;

    /** 所属顶级评论 ID；顶级评论自身为 0。 */
    private Long rootId;

    private Long replyToUserId;

    private String content;

    /** visible / deleted。 */
    private String status;

    private Integer replyCount;

    private LocalDateTime createdAt;
}
