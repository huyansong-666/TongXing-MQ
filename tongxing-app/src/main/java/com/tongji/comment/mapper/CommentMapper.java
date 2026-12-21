package com.tongji.comment.mapper;

import com.tongji.comment.model.Comment;
import com.tongji.comment.model.CommentView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface CommentMapper {

    int insert(Comment comment);

    Comment findById(@Param("id") long id);

    /** 顶级评论分页（按时间倒序）。 */
    List<CommentView> listTopLevel(@Param("postId") long postId,
                                   @Param("limit") int limit,
                                   @Param("offset") int offset);

    long countTopLevel(@Param("postId") long postId);

    /** 某个顶级评论下的回复（按时间正序）。 */
    List<CommentView> listReplies(@Param("rootId") long rootId,
                                  @Param("limit") int limit,
                                  @Param("offset") int offset);

    long countReplies(@Param("rootId") long rootId);

    int softDelete(@Param("id") long id);

    /** 删除顶级评论时级联软删其回复，返回受影响行数。 */
    int softDeleteReplies(@Param("rootId") long rootId);

    int incrementReplyCount(@Param("rootId") long rootId, @Param("delta") int delta);

    int resetReplyCount(@Param("rootId") long rootId);
}
