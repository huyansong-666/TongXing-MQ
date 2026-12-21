import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import AppLayout from "@/components/layout/AppLayout";
import MainHeader from "@/components/layout/MainHeader";
import CourseCard from "@/components/cards/CourseCard";
import LikeFavBar from "@/components/common/LikeFavBar";
import AuthStatus from "@/features/auth/AuthStatus";
import { useAuth } from "@/context/AuthContext";
import { learningService } from "@/services/learningService";
import type { FeedItem } from "@/types/knowpost";
import styles from "./LearningPage.module.css";

const LearningPage = () => {
  const navigate = useNavigate();
  const { user, tokens, isLoading: authLoading } = useAuth();
  const [items, setItems] = useState<FeedItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const accessToken = tokens?.accessToken;

  useEffect(() => {
    if (authLoading) return;
    if (!accessToken) {
      setItems([]);
      return;
    }
    let cancelled = false;
    const run = async () => {
      setLoading(true);
      setError(null);
      try {
        const resp = await learningService.list(1, 50, accessToken);
        if (!cancelled) setItems(resp.items ?? []);
      } catch (err) {
        if (!cancelled) setError(err instanceof Error ? err.message : "想去清单加载失败");
      } finally {
        if (!cancelled) setLoading(false);
      }
    };
    run();
    return () => { cancelled = true; };
  }, [authLoading, accessToken]);

  const parseTagJson = (tagJson?: string): string[] => {
    try {
      return tagJson
        ? (JSON.parse(tagJson) as unknown[]).filter((t) => typeof t === "string") as string[]
        : [];
    } catch {
      return [];
    }
  };

  return (
    <AppLayout
      header={
        <MainHeader
          headline="想去清单"
          subtitle="把想去的路线留到下次出发"
          rightSlot={<AuthStatus />}
        />
      }
    >
      {/* 未登录 */}
      {!authLoading && !user ? (
        <div className={styles.emptyCard}>
          <div className={styles.icon}>📚</div>
          <div className={styles.title}>登录后查看你的想去清单</div>
          <div className={styles.description}>把感兴趣的游记加入清单，随时回来继续看</div>
          <button
            type="button"
            className="ghost-button"
            onClick={() => navigate("/login", { state: { from: "/learn" } })}
          >
            去登录
          </button>
        </div>
      ) : null}

      {/* 已登录但还没有内容 */}
      {!authLoading && user && !loading && items.length === 0 ? (
        <div className={styles.emptyCard}>
          <div className={styles.icon}>📚</div>
          <div className={styles.title}>还没有加入清单的内容</div>
          <div className={styles.description}>
            在游记卡片上点「想去」，就能加入清单
          </div>
          <button type="button" className="ghost-button" onClick={() => navigate("/")}>
            前往首页
          </button>
        </div>
      ) : null}

      {error ? <div style={{ color: "var(--color-danger)", padding: "8px 4px" }}>{error}</div> : null}

      {user && items.length > 0 ? (
        <>
          <div className={styles.summary}>已加入 {items.length} 篇内容</div>
          <div className={styles.masonry}>
            {items.map((item) => (
              <div key={item.id} className={styles.masonryItem}>
                <CourseCard
                  id={item.id}
                  title={item.title}
                  summary={item.description ?? ""}
                  tags={item.tags ?? []}
                  authorTags={parseTagJson(item.tagJson)}
                  teacher={{ name: item.authorNickname, avatarUrl: item.authorAvatar }}
                  coverImage={item.coverImage}
                  to={`/post/${item.id}`}
                  footerExtra={
                    <LikeFavBar
                      entityId={item.id}
                      compact
                      initialState={{ liked: item.liked, faved: item.faved, learning: true }}
                      initialCounts={{ like: item.likeCount ?? 0, fav: item.favoriteCount ?? 0 }}
                    />
                  }
                />
              </div>
            ))}
          </div>
        </>
      ) : null}

      {loading ? <div style={{ padding: 16 }}>加载中…</div> : null}
    </AppLayout>
  );
};

export default LearningPage;
