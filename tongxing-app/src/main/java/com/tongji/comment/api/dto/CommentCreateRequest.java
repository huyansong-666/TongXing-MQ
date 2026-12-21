package com.tongji.comment.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 发表评论请求。
 *
 * @param content  评论内容
 * @param parentId 被回复的评论 ID；为空表示顶级评论
 */
public record CommentCreateRequest(
        @NotBlank(message = "评论内容不能为空")
        @Size(max = 1000, message = "评论最多 1000 字")
        String content,
        Long parentId) {
}
