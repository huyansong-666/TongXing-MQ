package com.tongji.notification.mapper;

import com.tongji.notification.model.Notification;
import com.tongji.notification.model.NotificationView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface NotificationMapper {

    /**
     * 幂等插入：dedup_key 唯一，重复消费返回 0，不产生第二条通知。
     */
    int insertIgnore(Notification notification);

    List<NotificationView> list(@Param("recipientId") long recipientId,
                                @Param("unreadOnly") boolean unreadOnly,
                                @Param("limit") int limit,
                                @Param("offset") int offset);

    long count(@Param("recipientId") long recipientId,
               @Param("unreadOnly") boolean unreadOnly);

    long countUnread(@Param("recipientId") long recipientId);

    int markRead(@Param("recipientId") long recipientId, @Param("ids") List<Long> ids);

    int markAllRead(@Param("recipientId") long recipientId);
}
