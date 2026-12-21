export type RankItem = {
  rank: number;
  postId: string;
  title: string;
  description?: string;
  coverImage?: string | null;
  authorNickname?: string;
  authorAvatar?: string;
  commentCount?: number;
  heat: number;
};

export type Category = {
  id: number;
  name: string;
  sortOrder: number;
};

export type CategoryPost = {
  postId: string;
  title: string;
  description?: string;
  coverImage?: string | null;
  authorNickname?: string;
  authorAvatar?: string;
  commentCount?: number;
  publishTime?: string;
};

export type CategoryPostPage = {
  items: CategoryPost[];
  page: number;
  size: number;
  total: number;
  hasMore: boolean;
};
