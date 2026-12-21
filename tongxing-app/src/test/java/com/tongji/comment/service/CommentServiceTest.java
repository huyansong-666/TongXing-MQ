package com.tongji.comment.service;

import com.tongji.comment.api.dto.CommentCreateRequest;
import com.tongji.comment.event.CommentCreatedEvent;
import com.tongji.comment.mapper.CommentMapper;
import com.tongji.comment.model.Comment;
import com.tongji.common.exception.BusinessException;
import com.tongji.knowpost.id.SnowflakeIdGenerator;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.notification.event.NotificationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock
    private CommentMapper commentMapper;
    @Mock
    private KnowPostMapper knowPostMapper;
    @Mock
    private NotificationEventPublisher notificationEventPublisher;
    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private CommentService commentService;

    @BeforeEach
    void setUp() {
        commentService = new CommentService(commentMapper, knowPostMapper,
                new SnowflakeIdGenerator(), notificationEventPublisher, applicationEventPublisher);
    }

    @Test
    void createTopLevelShouldIncrementCountAndNotifyPostOwner() {
        when(knowPostMapper.findOwnerId(100L)).thenReturn(7L);

        commentService.create(5L, 100L, new CommentCreateRequest("  写得好  ", null));

        ArgumentCaptor<Comment> captor = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(captor.capture());
        Comment saved = captor.getValue();
        assertThat(saved.getPostId()).isEqualTo(100L);
        assertThat(saved.getUserId()).isEqualTo(5L);
        assertThat(saved.getParentId()).isZero();
        assertThat(saved.getRootId()).isZero();
        assertThat(saved.getContent()).isEqualTo("写得好");
        assertThat(saved.getStatus()).isEqualTo("visible");

        verify(knowPostMapper).incrementCommentCount(100L, 1);
        verify(notificationEventPublisher).comment(100L, 7L, 5L, saved.getId(), "写得好", false);
        verify(applicationEventPublisher).publishEvent(new CommentCreatedEvent(100L));
    }

    @Test
    void replyShouldAttachToRootAndNotifyRepliedUser() {
        Comment parent = new Comment();
        parent.setId(200L);
        parent.setPostId(100L);
        parent.setUserId(9L);
        parent.setRootId(0L);
        parent.setStatus("visible");
        when(knowPostMapper.findOwnerId(100L)).thenReturn(7L);
        when(commentMapper.findById(200L)).thenReturn(parent);

        commentService.create(5L, 100L, new CommentCreateRequest("同意", 200L));

        ArgumentCaptor<Comment> captor = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(captor.capture());
        Comment saved = captor.getValue();
        assertThat(saved.getParentId()).isEqualTo(200L);
        assertThat(saved.getRootId()).isEqualTo(200L);
        assertThat(saved.getReplyToUserId()).isEqualTo(9L);

        verify(commentMapper).incrementReplyCount(200L, 1);
        verify(notificationEventPublisher).comment(100L, 9L, 5L, saved.getId(), "同意", true);
    }

    @Test
    void replyToReplyShouldKeepSameRoot() {
        Comment parent = new Comment();
        parent.setId(201L);
        parent.setPostId(100L);
        parent.setUserId(9L);
        parent.setRootId(200L);
        parent.setStatus("visible");
        when(knowPostMapper.findOwnerId(100L)).thenReturn(7L);
        when(commentMapper.findById(201L)).thenReturn(parent);

        commentService.create(5L, 100L, new CommentCreateRequest("再回复", 201L));

        ArgumentCaptor<Comment> captor = ArgumentCaptor.forClass(Comment.class);
        verify(commentMapper).insert(captor.capture());
        assertThat(captor.getValue().getRootId()).isEqualTo(200L);
        verify(commentMapper).incrementReplyCount(200L, 1);
    }

    @Test
    void deleteRootShouldCascadeRepliesAndAdjustCountOnce() {
        Comment root = new Comment();
        root.setId(300L);
        root.setPostId(100L);
        root.setUserId(5L);
        root.setParentId(0L);
        root.setStatus("visible");
        when(commentMapper.findById(300L)).thenReturn(root);
        when(knowPostMapper.findOwnerId(100L)).thenReturn(7L);
        when(commentMapper.softDeleteReplies(300L)).thenReturn(2);

        commentService.delete(5L, 300L);

        verify(commentMapper).softDelete(300L);
        verify(commentMapper).softDeleteReplies(300L);
        verify(commentMapper).resetReplyCount(300L);
        // 1 条主评论 + 2 条回复
        verify(knowPostMapper).incrementCommentCount(100L, -3);
    }

    @Test
    void deleteShouldRejectNonAuthorNonOwner() {
        Comment comment = new Comment();
        comment.setId(300L);
        comment.setPostId(100L);
        comment.setUserId(5L);
        comment.setParentId(0L);
        comment.setStatus("visible");
        when(commentMapper.findById(300L)).thenReturn(comment);
        when(knowPostMapper.findOwnerId(100L)).thenReturn(7L);

        assertThatThrownBy(() -> commentService.delete(9L, 300L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权");

        verify(commentMapper, never()).softDelete(anyLong());
        verify(knowPostMapper, never()).incrementCommentCount(anyLong(), anyInt());
    }

    @Test
    void createShouldRejectMissingPost() {
        when(knowPostMapper.findOwnerId(999L)).thenReturn(null);

        assertThatThrownBy(() -> commentService.create(5L, 999L, new CommentCreateRequest("hi", null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("知文不存在");

        verify(commentMapper, never()).insert(any());
    }
}
