export type NotificationType = "FOLLOW" | "LIKE" | "COMMENT" | "SYSTEM";

export type NotificationItem = {
  id: number;
  type: NotificationType;
  actorId?: number | null;
  actorNickname?: string | null;
  actorAvatar?: string | null;
  targetType?: string | null;
  targetId?: number | null;
  content?: string | null;
  isRead: boolean;
  createdAt: string;
};

export type NotificationPage = {
  items: NotificationItem[];
  page: number;
  size: number;
  total: number;
  unreadCount: number;
  hasMore: boolean;
};
