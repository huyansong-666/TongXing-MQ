import { useCallback, useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import AppLayout from "@/components/layout/AppLayout";
import MainHeader from "@/components/layout/MainHeader";
import AuthStatus from "@/features/auth/AuthStatus";
import { useAuth } from "@/context/AuthContext";
import { notificationService } from "@/services/notificationService";
import type { NotificationItem } from "@/types/notification";
import styles from "./NotificationsPage.module.css";

type Tab = "all" | "unread";

const typeMeta: Record<string, { icon: string; label: string; tone: string }> = {
  FOLLOW: { icon: "＋", label: "关注", tone: "follow" },
  LIKE: { icon: "♥", label: "点赞", tone: "like" },
  COMMENT: { icon: "💬", label: "评论", tone: "comment" },
  SYSTEM: { icon: "🔔", label: "系统", tone: "system" }
};

const formatTime = (value: string): string => {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString("zh-CN", { hour12: false });
};

const NotificationsPage = () => {
  const { user, tokens, isLoading } = useAuth();
  const navigate = useNavigate();

  const [tab, setTab] = useState<Tab>("all");
  const [items, setItems] = useState<NotificationItem[]>([]);
  const [page, setPage] = useState(1);
  const [hasMore, setHasMore] = useState(false);
  const [unread, setUnread] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(
    async (targetPage: number, append: boolean, unreadOnly: boolean) => {
      if (!tokens?.accessToken) return;
      setLoading(true);
      setError(null);
      try {
        const resp = await notificationService.list(targetPage, 20, unreadOnly, tokens.accessToken);
        setItems(prev => (append ? [...prev, ...resp.items] : resp.items));
        setPage(resp.page);
        setHasMore(resp.hasMore);
        setUnread(resp.unreadCount ?? 0);
      } catch (e) {
        setError(e instanceof Error ? e.message : "通知加载失败");
      } finally {
        setLoading(false);
      }
    },
    [tokens?.accessToken]
  );

  useEffect(() => {
    if (!tokens?.accessToken) return;
    setItems([]);
    void load(1, false, tab === "unread");
  }, [tab, tokens?.accessToken, load]);

  const markAll = async () => {
    if (!tokens?.accessToken) return;
    try {
      await notificationService.markRead(tokens.accessToken, { all: true });
      setUnread(0);
      setItems(prev => prev.map(item => ({ ...item, isRead: true })));
    } catch (e) {
      setError(e instanceof Error ? e.message : "标记已读失败");
    }
  };

  const openItem = async (item: NotificationItem) => {
    if (!item.isRead && tokens?.accessToken) {
      try {
        await notificationService.markRead(tokens.accessToken, { ids: [item.id] });
        setUnread(count => Math.max(0, count - 1));
        setItems(prev => prev.map(row => (row.id === item.id ? { ...row, isRead: true } : row)));
      } catch {
        // 已读失败不阻塞跳转
      }
    }
    if (item.targetType === "POST" && item.targetId) {
      navigate(`/post/${item.targetId}`);
    }
  };

  if (isLoading) {
    return (
      <AppLayout header={<MainHeader headline="通知中心" rightSlot={<AuthStatus />} />}>
        <div className={styles.tip}>加载登录状态…</div>
      </AppLayout>
    );
  }

  if (!user) {
    return (
      <AppLayout header={<MainHeader headline="通知中心" rightSlot={<AuthStatus />} />}>
        <div className={styles.emptyCard}>
          <p>登录后查看你的关注、点赞、评论和系统通知。</p>
          <button type="button" className="ghost-button" onClick={() => navigate("/login")}>去登录</button>
        </div>
      </AppLayout>
    );
  }

  return (
    <AppLayout
      header={
        <MainHeader
          headline="通知中心"
          subtitle={unread > 0 ? `${unread} 条未读` : "全部已读"}
          tabs={[
            { id: "all", label: "全部", active: tab === "all", onSelect: () => setTab("all") },
            {
              id: "unread",
              label: "未读",
              active: tab === "unread",
              badge: unread > 0 ? unread : undefined,
              onSelect: () => setTab("unread")
            }
          ]}
          rightSlot={<AuthStatus />}
        />
      }
    >
      <div className={styles.card}>
        <div className={styles.toolbar}>
          <span>{items.length} 条记录</span>
          <button type="button" onClick={markAll} disabled={unread === 0}>全部标记已读</button>
        </div>

        {error ? <div className={styles.error}>{error}</div> : null}

        <div className={styles.list}>
          {items.map(item => {
            const meta = typeMeta[item.type] ?? typeMeta.SYSTEM;
            return (
              <button
                key={item.id}
                type="button"
                className={`${styles.item} ${item.isRead ? "" : styles.unread}`}
                onClick={() => openItem(item)}
              >
                <span className={`${styles.icon} ${styles[meta.tone]}`}>{meta.icon}</span>
                <span className={styles.main}>
                  <span className={styles.title}>
                    {item.actorNickname ? <b>{item.actorNickname}</b> : null}
                    {item.actorNickname ? " " : ""}
                    {item.content ?? meta.label}
                  </span>
                  <span className={styles.meta}>
                    {meta.label} · {formatTime(item.createdAt)}
                    {item.targetType === "POST" && item.targetId ? " · 点击查看游记" : ""}
                  </span>
                </span>
                {!item.isRead ? <span className={styles.dot} /> : null}
              </button>
            );
          })}
          {!loading && items.length === 0 ? (
            <div className={styles.tip}>{tab === "unread" ? "没有未读通知" : "暂无通知"}</div>
          ) : null}
          {loading ? <div className={styles.tip}>加载中…</div> : null}
        </div>

        {hasMore ? (
          <button
            type="button"
            className={styles.more}
            disabled={loading}
            onClick={() => load(page + 1, true, tab === "unread")}
          >
            {loading ? "加载中…" : "加载更多"}
          </button>
        ) : null}
      </div>
    </AppLayout>
  );
};

export default NotificationsPage;
