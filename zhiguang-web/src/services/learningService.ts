import { apiFetch } from "./apiClient";
import type { LearningStatusResponse, LearningActionResponse } from "@/types/learning";
import type { FeedResponse } from "@/types/knowpost";

const LEARNING_PREFIX = "/api/v1/learning";

/**
 * 学习列表服务。
 *
 * 「学习」与点赞 / 收藏是相互独立的三层：
 *   点赞 = 认可  收藏 = 留存  加入学习 = 我打算认真学这篇
 * 加入学习的内容会出现在「我的学习」页面。
 */
export const learningService = {
  /** 加入学习列表（重复加入是幂等的，changed 会返回 false） */
  add: (postId: string, accessToken: string) =>
    apiFetch<LearningActionResponse>(`${LEARNING_PREFIX}/${postId}`, {
      method: "POST",
      accessToken
    }),

  /** 移出学习列表 */
  remove: (postId: string, accessToken: string) =>
    apiFetch<LearningActionResponse>(`${LEARNING_PREFIX}/${postId}`, {
      method: "DELETE",
      accessToken
    }),

  /** 查询某篇知文是否已在学习列表中，用于按钮初始状态 */
  status: (postId: string, accessToken: string) =>
    apiFetch<LearningStatusResponse>(`${LEARNING_PREFIX}/status?postId=${postId}`, {
      accessToken
    }),

  /** 分页查询我的学习列表，返回结构与首页 Feed 一致，可直接复用卡片 */
  list: (page = 1, size = 20, accessToken: string) =>
    apiFetch<FeedResponse>(`${LEARNING_PREFIX}?page=${page}&size=${size}`, {
      accessToken
    }),

  /** 学习列表条数 */
  count: (accessToken: string) =>
    apiFetch<{ count: number }>(`${LEARNING_PREFIX}/count`, { accessToken })
};
