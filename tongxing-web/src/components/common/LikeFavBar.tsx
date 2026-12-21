import { useEffect, useState } from "react";
import { useNavigate, useLocation } from "react-router-dom";
import { useAuth } from "@/context/AuthContext";
import { knowpostService } from "@/services/knowpostService";
import { learningService } from "@/services/learningService";
import { HeartIcon, BookmarkIcon, StudyIcon } from "@/components/icons/Icon";
import styles from "./LikeFavBar.module.css";

type LikeFavBarProps = {
  entityId: string;
  entityType?: string; // default: "knowpost"
  initialCounts?: { like: number; fav: number };
  initialState?: { liked?: boolean; faved?: boolean; learning?: boolean };
  fetchCounts?: boolean; // if true, fetch counts on mount (requires auth per current policy)
  compact?: boolean;
  /** 是否显示「加入清单」按钮（默认显示） */
  showLearning?: boolean;
  className?: string;
};

const LikeFavBar = ({
  entityId,
  entityType = "knowpost",
  initialCounts,
  initialState,
  fetchCounts = false,
  compact = false,
  showLearning = true,
  className
}: LikeFavBarProps) => {
  const { tokens } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const iconSize = compact ? 18 : 20;

  const [likeCount, setLikeCount] = useState<number>(initialCounts?.like ?? 0);
  const [favCount, setFavCount] = useState<number>(initialCounts?.fav ?? 0);
  const [liked, setLiked] = useState<boolean>(initialState?.liked ?? false);
  const [faved, setFaved] = useState<boolean>(initialState?.faved ?? false);
  const [learning, setLearning] = useState<boolean>(initialState?.learning ?? false);
  const [loadingLike, setLoadingLike] = useState(false);
  const [loadingFav, setLoadingFav] = useState(false);
  const [loadingLearning, setLoadingLearning] = useState(false);

  useEffect(() => {
    let cancelled = false;
    const run = async () => {
      if (!fetchCounts) return;
      if (!tokens?.accessToken) return; // 当前策略：需鉴权
      try {
        const resp = await knowpostService.counters(entityId, tokens.accessToken, entityType);
        if (!cancelled) {
          const like = resp.counts?.like ?? 0;
          const fav = resp.counts?.fav ?? 0;
          setLikeCount(typeof like === "number" ? like : 0);
          setFavCount(typeof fav === "number" ? fav : 0);
        }
      } catch {
        // 忽略计数加载错误，保持初值
      }
    };
    run();
    return () => { cancelled = true; };
  }, [entityId, entityType, tokens?.accessToken, fetchCounts]);

  // 当初始状态变更时，同步到本地状态（例如从详情或列表传入）
  useEffect(() => {
    if (typeof initialState?.liked !== "undefined") {
      setLiked(!!initialState.liked);
    }
    if (typeof initialState?.faved !== "undefined") {
      setFaved(!!initialState.faved);
    }
    if (typeof initialState?.learning !== "undefined") {
      setLearning(!!initialState.learning);
    }
  }, [initialState?.liked, initialState?.faved, initialState?.learning]);

  // 列表接口不返回 learning 状态，登录后单独查一次
  useEffect(() => {
    if (!showLearning) return;
    if (typeof initialState?.learning !== "undefined") return;
    if (!tokens?.accessToken) {
      setLearning(false);
      return;
    }
    let cancelled = false;
    learningService.status(entityId, tokens.accessToken)
      .then(resp => { if (!cancelled) setLearning(!!resp.learning); })
      .catch(() => { /* 查询失败就按未加入处理，不打扰用户 */ });
    return () => { cancelled = true; };
  }, [entityId, tokens?.accessToken, showLearning, initialState?.learning]);

  const mustLogin = () => {
    navigate("/login", { state: { from: location.pathname } });
  };

  const onLikeClick = async (e: React.MouseEvent) => {
    e.preventDefault();
    e.stopPropagation(); // 避免卡片 Link 导航
    if (!tokens?.accessToken) {
      mustLogin();
      return;
    }
    if (loadingLike) return;
    setLoadingLike(true);
    try {
      if (!liked) {
        const resp = await knowpostService.like(entityId, tokens.accessToken, entityType);
        setLiked(resp.liked);
        if (resp.changed && resp.liked) setLikeCount((c) => c + 1);
      } else {
        const resp = await knowpostService.unlike(entityId, tokens.accessToken, entityType);
        setLiked(resp.liked);
        if (resp.changed && !resp.liked) setLikeCount((c) => Math.max(0, c - 1));
      }
    } catch {
      // 可选：提示错误
    } finally {
      setLoadingLike(false);
    }
  };

  const onFavClick = async (e: React.MouseEvent) => {
    e.preventDefault();
    e.stopPropagation();
    if (!tokens?.accessToken) {
      mustLogin();
      return;
    }
    if (loadingFav) return;
    setLoadingFav(true);
    try {
      if (!faved) {
        const resp = await knowpostService.fav(entityId, tokens.accessToken, entityType);
        setFaved(resp.faved);
        if (resp.changed && resp.faved) setFavCount((c) => c + 1);
      } else {
        const resp = await knowpostService.unfav(entityId, tokens.accessToken, entityType);
        setFaved(resp.faved);
        if (resp.changed && !resp.faved) setFavCount((c) => Math.max(0, c - 1));
      }
    } catch {
      // 可选：提示错误
    } finally {
      setLoadingFav(false);
    }
  };

  const onLearningClick = async (e: React.MouseEvent) => {
    e.preventDefault();
    e.stopPropagation();
    if (!tokens?.accessToken) {
      mustLogin();
      return;
    }
    if (loadingLearning) return;
    setLoadingLearning(true);
    try {
      if (!learning) {
        const resp = await learningService.add(entityId, tokens.accessToken);
        setLearning(resp.learning);
      } else {
        const resp = await learningService.remove(entityId, tokens.accessToken);
        setLearning(resp.learning);
      }
    } catch {
      // 可选：提示错误
    } finally {
      setLoadingLearning(false);
    }
  };

  return (
    <div className={`${styles._bar} ${compact ? styles.compact : ""} ${className ?? ""}`.trim()}>
      <button
        type="button"
        className={`${styles.btn} ${liked ? styles.liked : ""} ${loadingLike ? styles.disabled : ""}`}
        onClick={onLikeClick}
        aria-pressed={liked}
        aria-label={liked ? "取消点赞" : "点赞"}
      >
        <HeartIcon width={iconSize} height={iconSize} />
        <span className={styles.count}>{likeCount}</span>
      </button>
      <button
        type="button"
        className={`${styles.btn} ${faved ? styles.faved : ""} ${loadingFav ? styles.disabled : ""}`}
        onClick={onFavClick}
        aria-pressed={faved}
        aria-label={faved ? "取消收藏" : "收藏"}
      >
        <BookmarkIcon width={iconSize} height={iconSize} />
        <span className={styles.count}>{favCount}</span>
      </button>
      {showLearning ? (
        <button
          type="button"
          className={`${styles.btn} ${learning ? styles.learning : ""} ${loadingLearning ? styles.disabled : ""}`}
          onClick={onLearningClick}
          aria-pressed={learning}
          aria-label={learning ? "已在清单，点击移出" : "加入清单"}
          title={learning ? "已加入清单，点击移出" : "加入清单"}
        >
          <StudyIcon width={iconSize} height={iconSize} />
          <span className={styles.count}>{learning ? "已加入" : "想去"}</span>
        </button>
      ) : null}
    </div>
  );
};

export default LikeFavBar;