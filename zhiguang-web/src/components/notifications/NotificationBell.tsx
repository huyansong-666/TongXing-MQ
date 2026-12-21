import { useCallback, useEffect, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useAuth } from "@/context/AuthContext";
import { notificationService } from "@/services/notificationService";
import type { NotificationItem } from "@/types/notification";
import styles from "./NotificationBell.module.css";

const typeMeta: Record<string, { icon: string; label: string; tone: string }> = {
  FOLLOW: { icon: "＋", label: "关注", tone: "follow" },
  LIKE: { icon: "♥", label: "点赞", tone: "like" },
  COMMENT: { icon: "💬", label: "评论", tone: "comment" },
  SYSTEM: { icon: "🔔", label: "系统", tone: "system" }
};

const formatTime = (value: string): string => {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";
  const diff = Date.now() - date.getTime();
  if (diff < 60_000) return "刚刚";
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟前`;
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时前`;
  return `${Math.floor(diff / 86_400_000)} 天前`;
};

const NotificationBell = () => {
  const { user, tokens } = useAuth();
  const navigate = useNavigate();
  const wrapRef = useRef<HTMLDivElement | null>(null);
  const [open, setOpen] = useState(false);
  const [unread, setUnread] = useState(0);
  const [items, setItems] = useState<NotificationItem[]>([]);
  const [loading, setLoading] = useState(false);

  const refreshUnread = useCallback(async () => {
    if (!tokens?.accessToken) {
      setUnread(0);
      return;
    }
    try {
      const resp = await notificationService.unreadCount(tokens.accessToken);
      setUnread(resp.count ?? 0);
    } catch {
      // 通知未读数是旁路信息，失败静默
    }
  }, [tokens?.accessToken]);

  useEffect(() => {
    void refreshUnread();
    const timer = window.setInterval(() => void refreshUnread(), 60_000);
    return () => window.clearInterval(timer);
  }, [refreshUnread]);

  useEffect(() => {
    if (!open) return;
    const onDocClick = (event: MouseEvent) => {
      if (!wrapRef.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    };
    document.addEventListener("mousedown", onDocClick, true);
    return () => document.removeEventListener("mousedown", onDocClick, true);
  }, [open]);

  if (!user) return null;

  const toggle = async () => {
    const next = !open;
    setOpen(next);
    if (!next || !tokens?.accessToken) return;
    setLoading(true);
    try {
      const resp = await notificationService.list(1, 8, false, tokens.accessToken);
      setItems(resp.items ?? []);
      setUnread(resp.unreadCount ?? 0);
    } catch {
      setItems([]);
    } finally {
      setLoading(false);
    }
  };

  const markAll = async () => {
    if (!tokens?.accessToken) return;
    try {
      await notificationService.markRead(tokens.accessToken, { all: true });
      setUnread(0);
      setItems(prev => prev.map(item => ({ ...item, isRead: true })));
    } catch {
      // 保持原状态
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
    setOpen(false);
    if (item.targetType === "POST" && item.targetId) {
      navigate(`/post/${item.targetId}`);
    } else if (item.type === "FOLLOW") {
      navigate("/profile");
    }
  };

  return (
    <div className={styles.wrap} ref={wrapRef}>
      <button type="button" className={styles.bell} onClick={toggle} aria-label="通知" aria-expanded={open}>
        <svg width="20" height="20" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path
            d="M6 9a6 6 0 1 1 12 0c0 4 1.5 5.5 2 6H4c.5-.5 2-2 2-6Z"
            stroke="currentColor"
            strokeWidth="1.6"
            strokeLinejoin="round"
          />
          <path d="M9.5 18.5a2.5 2.5 0 0 0 5 0" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" />
        </svg>
        {unread > 0 ? <span className={styles.badge}>{unread > 99 ? "99+" : unread}</span> : null}
      </button>

      {open ? (
        <div className={styles.panel}>
          <div className={styles.panelHead}>
            <strong>通知</strong>
            <button type="button" onClick={markAll} disabled={unread === 0}>全部已读</button>
          </div>
          <div className={styles.list}>
            {loading ? <div className={styles.empty}>加载中…</div> : null}
            {!loading && items.length === 0 ? <div className={styles.empty}>暂无通知</div> : null}
            {!loading && items.map(item => {
              const meta = typeMeta[item.type] ?? typeMeta.SYSTEM;
              return (
                <button
                  key={item.id}
                  type="button"
                  className={`${styles.item} ${item.isRead ? "" : styles.unread}`}
                  onClick={() => openItem(item)}
                >
                  <span className={`${styles.icon} ${styles[meta.tone]}`}>{meta.icon}</span>
                  <span className={styles.itemMain}>
                    <span className={styles.itemTitle}>
                      {item.actorNickname ? `${item.actorNickname} ` : ""}
                      {item.content ?? meta.label}
                    </span>
                    <span className={styles.itemTime}>{formatTime(item.createdAt)}</span>
                  </span>
                  {!item.isRead ? <span className={styles.dot} /> : null}
                </button>
              );
            })}
          </div>
          <button
            type="button"
            className={styles.viewAll}
            onClick={() => { setOpen(false); navigate("/notifications"); }}
          >
            查看全部通知
          </button>
        </div>
      ) : null}
    </div>
  );
};

export default NotificationBell;
