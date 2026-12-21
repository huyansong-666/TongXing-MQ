import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { commentService } from "@/services/commentService";
import { useAuth } from "@/context/AuthContext";
import type { CommentItem } from "@/types/comment";
import styles from "./CommentSection.module.css";

type CommentSectionProps = {
  postId: string;
  postAuthorId?: string | number;
  onCountChange?: (total: number) => void;
};

type ReplyState = {
  items: CommentItem[];
  page: number;
  hasMore: boolean;
  loading: boolean;
  open: boolean;
};

const formatTime = (value: string): string => {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  const diff = Date.now() - date.getTime();
  if (diff < 60_000) return "刚刚";
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟前`;
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时前`;
  if (diff < 7 * 86_400_000) return `${Math.floor(diff / 86_400_000)} 天前`;
  return date.toLocaleDateString("zh-CN");
};

const CommentSection = ({ postId, postAuthorId, onCountChange }: CommentSectionProps) => {
  const { user, tokens } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const composerRef = useRef<HTMLTextAreaElement | null>(null);

  const [items, setItems] = useState<CommentItem[]>([]);
  const [page, setPage] = useState(1);
  const [total, setTotal] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [content, setContent] = useState("");
  const [replyTo, setReplyTo] = useState<{ id: string; nickname: string } | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const [replies, setReplies] = useState<Record<string, ReplyState>>({});

  // 父组件可能传内联函数，用 ref 固定引用，避免 load 每次渲染都变化导致重复请求
  const onCountChangeRef = useRef(onCountChange);
  useEffect(() => {
    onCountChangeRef.current = onCountChange;
  }, [onCountChange]);

  const canDelete = useCallback(
    (comment: CommentItem) => {
      if (!user) return false;
      return String(user.id) === comment.userId || String(user.id) === String(postAuthorId ?? "");
    },
    [user, postAuthorId]
  );

  const load = useCallback(
    async (targetPage: number, append: boolean) => {
      if (append) setLoadingMore(true);
      else setLoading(true);
      setError(null);
      try {
        const resp = await commentService.list(postId, targetPage, 20);
        setItems(prev => (append ? [...prev, ...resp.items] : resp.items));
        setPage(resp.page);
        setTotal(resp.total);
        setHasMore(resp.hasMore);
        onCountChangeRef.current?.(resp.total);
      } catch (e) {
        setError(e instanceof Error ? e.message : "评论加载失败");
      } finally {
        setLoading(false);
        setLoadingMore(false);
      }
    },
    [postId]
  );

  useEffect(() => {
    setItems([]);
    setReplies({});
    void load(1, false);
  }, [load]);

  const loadReplies = useCallback(
    async (commentId: string, targetPage: number, append: boolean) => {
      setReplies(prev => ({
        ...prev,
        [commentId]: {
          items: prev[commentId]?.items ?? [],
          page: prev[commentId]?.page ?? 1,
          hasMore: prev[commentId]?.hasMore ?? false,
          open: true,
          loading: true
        }
      }));
      try {
        const resp = await commentService.replies(commentId, targetPage, 20);
        setReplies(prev => ({
          ...prev,
          [commentId]: {
            items: append ? [...(prev[commentId]?.items ?? []), ...resp.items] : resp.items,
            page: resp.page,
            hasMore: resp.hasMore,
            loading: false,
            open: true
          }
        }));
      } catch {
        setReplies(prev => ({
          ...prev,
          [commentId]: {
            items: prev[commentId]?.items ?? [],
            page: prev[commentId]?.page ?? 1,
            hasMore: prev[commentId]?.hasMore ?? false,
            loading: false,
            open: true
          }
        }));
      }
    },
    []
  );

  const toggleReplies = (comment: CommentItem) => {
    const state = replies[comment.id];
    if (state?.open) {
      setReplies(prev => ({ ...prev, [comment.id]: { ...state, open: false } }));
      return;
    }
    if (state?.items?.length) {
      setReplies(prev => ({ ...prev, [comment.id]: { ...state, open: true } }));
      return;
    }
    void loadReplies(comment.id, 1, false);
  };

  const beginReply = (target: { id: string; nickname: string }) => {
    setReplyTo(target);
    composerRef.current?.focus();
    composerRef.current?.scrollIntoView({ behavior: "smooth", block: "center" });
  };

  const submit = async () => {
    const text = content.trim();
    if (!text) return;
    if (!tokens?.accessToken) {
      navigate("/login", { state: { from: location.pathname } });
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      await commentService.create(
        postId,
        { content: text, parentId: replyTo?.id },
        tokens.accessToken
      );
      setContent("");
      setReplyTo(null);
      setReplies({});
      await load(1, false);
    } catch (e) {
      setError(e instanceof Error ? e.message : "评论发表失败");
    } finally {
      setSubmitting(false);
    }
  };

  const remove = async (comment: CommentItem) => {
    if (!tokens?.accessToken) return;
    if (!window.confirm("确认删除这条评论吗？")) return;
    try {
      await commentService.remove(comment.id, tokens.accessToken);
      setReplies({});
      await load(1, false);
    } catch (e) {
      setError(e instanceof Error ? e.message : "删除失败");
    }
  };

  const emptyText = useMemo(
    () => (loading ? "评论加载中…" : "还没有评论，来说两句吧"),
    [loading]
  );

  const renderComment = (comment: CommentItem, isReply = false) => (
    <div key={comment.id} className={isReply ? styles.replyItem : styles.commentItem}>
      <div className={styles.avatar}>
        {comment.avatar ? (
          <img src={comment.avatar} alt={comment.nickname} />
        ) : (
          <span>{comment.nickname?.charAt(0) || "?"}</span>
        )}
      </div>
      <div className={styles.commentMain}>
        <div className={styles.commentHead}>
          <span className={styles.nickname}>{comment.nickname}</span>
          <span className={styles.time}>{formatTime(comment.createdAt)}</span>
        </div>
        <div className={styles.content}>
          {comment.replyToNickname ? (
            <span className={styles.replyTo}>回复 @{comment.replyToNickname}：</span>
          ) : null}
          {comment.content}
        </div>
        <div className={styles.actions}>
          <button type="button" onClick={() => beginReply({ id: comment.id, nickname: comment.nickname })}>
            回复
          </button>
          {canDelete(comment) ? (
            <button type="button" className={styles.danger} onClick={() => remove(comment)}>
              删除
            </button>
          ) : null}
        </div>

        {!isReply && comment.replyCount > 0 ? (
          <div className={styles.replyBlock}>
            <button type="button" className={styles.replyToggle} onClick={() => toggleReplies(comment)}>
              {replies[comment.id]?.open ? "收起回复" : `查看 ${comment.replyCount} 条回复`}
            </button>
            {replies[comment.id]?.open ? (
              <div className={styles.replyList}>
                {replies[comment.id].loading && !replies[comment.id].items.length ? (
                  <div className={styles.tip}>回复加载中…</div>
                ) : null}
                {replies[comment.id].items.map(reply => renderComment(reply, true))}
                {replies[comment.id].hasMore ? (
                  <button
                    type="button"
                    className={styles.moreReplies}
                    onClick={() => loadReplies(comment.id, replies[comment.id].page + 1, true)}
                  >
                    加载更多回复
                  </button>
                ) : null}
              </div>
            ) : null}
          </div>
        ) : null}
      </div>
    </div>
  );

  return (
    <section className={styles.section}>
      <div className={styles.head}>
        <h3>评论</h3>
        <span className={styles.count}>{total}</span>
      </div>

      <div className={styles.composer}>
        {replyTo ? (
          <div className={styles.replyHint}>
            回复 @{replyTo.nickname}
            <button type="button" onClick={() => setReplyTo(null)}>取消</button>
          </div>
        ) : null}
        <textarea
          ref={composerRef}
          value={content}
          onChange={e => setContent(e.target.value)}
          maxLength={1000}
          placeholder={tokens?.accessToken ? "写下你的想法…" : "登录后参与评论"}
          rows={3}
        />
        <div className={styles.composerBottom}>
          <span className={styles.tip}>{content.length}/1000</span>
          <button
            type="button"
            className={styles.submit}
            disabled={submitting || (!!tokens?.accessToken && !content.trim())}
            onClick={submit}
          >
            {submitting ? "发表中…" : tokens?.accessToken ? "发表评论" : "登录后评论"}
          </button>
        </div>
      </div>

      {error ? <div className={styles.error}>{error}</div> : null}

      <div className={styles.list}>
        {items.map(item => renderComment(item))}
        {!loading && items.length === 0 ? <div className={styles.empty}>{emptyText}</div> : null}
        {loading && items.length === 0 ? <div className={styles.empty}>{emptyText}</div> : null}
      </div>

      {hasMore ? (
        <button
          type="button"
          className={styles.more}
          disabled={loadingMore}
          onClick={() => load(page + 1, true)}
        >
          {loadingMore ? "加载中…" : "加载更多评论"}
        </button>
      ) : null}
    </section>
  );
};

export default CommentSection;
