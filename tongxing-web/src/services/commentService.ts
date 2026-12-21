import { apiFetch } from "./apiClient";
import type { CommentPage, CreateCommentRequest } from "@/types/comment";

export const commentService = {
  list: (postId: string, page = 1, size = 20) =>
    apiFetch<CommentPage>(`/api/v1/knowposts/${postId}/comments?page=${page}&size=${size}`),

  replies: (commentId: string, page = 1, size = 20) =>
    apiFetch<CommentPage>(`/api/v1/comments/${commentId}/replies?page=${page}&size=${size}`),

  create: (postId: string, payload: CreateCommentRequest, accessToken: string) =>
    apiFetch<{ id: string }>(`/api/v1/knowposts/${postId}/comments`, {
      method: "POST",
      body: payload,
      accessToken
    }),

  remove: (commentId: string, accessToken: string) =>
    apiFetch<void>(`/api/v1/comments/${commentId}`, {
      method: "DELETE",
      accessToken
    })
};
