import { apiFetch } from "./apiClient";
import type { Category, CategoryPostPage, RankItem } from "@/types/rank";

export const discoveryService = {
  hotRank: (limit = 10) =>
    apiFetch<RankItem[]>(`/api/v1/rank/hot?limit=${limit}`),

  categories: () =>
    apiFetch<Category[]>("/api/v1/categories"),

  categoryPosts: (categoryId: number, page = 1, size = 20) =>
    apiFetch<CategoryPostPage>(`/api/v1/categories/${categoryId}/knowposts?page=${page}&size=${size}`)
};
