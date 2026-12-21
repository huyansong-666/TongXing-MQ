export type CommentItem = {
  id: string;
  postId: string;
  userId: string;
  nickname: string;
  avatar?: string;
  parentId: string;
  replyToUserId?: string;
  replyToNickname?: string;
  content: string;
  replyCount: number;
  createdAt: string;
};

export type CommentPage = {
  items: CommentItem[];
  page: number;
  size: number;
  total: number;
  hasMore: boolean;
};

export type CreateCommentRequest = {
  content: string;
  parentId?: string;
};
