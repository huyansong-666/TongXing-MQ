import { apiFetch } from "./apiClient";
import type { NotificationPage } from "@/types/notification";

export const notificationService = {
  list: (page = 1, size = 20, unreadOnly = false, accessToken?: string) =>
    apiFetch<NotificationPage>(
      `/api/v1/notifications?page=${page}&size=${size}&unreadOnly=${unreadOnly}`,
      { accessToken }
    ),

  unreadCount: (accessToken?: string) =>
    apiFetch<{ count: number }>("/api/v1/notifications/unread-count", { accessToken }),

  markRead: (accessToken: string, payload: { ids?: number[]; all?: boolean }) =>
    apiFetch<{ updated: number }>("/api/v1/notifications/read", {
      method: "POST",
      body: payload,
      accessToken
    })
};
