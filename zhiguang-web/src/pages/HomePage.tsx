import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import AppLayout from "@/components/layout/AppLayout";
import MainHeader from "@/components/layout/MainHeader";
import CourseCard from "@/components/cards/CourseCard";
import LikeFavBar from "@/components/common/LikeFavBar";
import AuthStatus from "@/features/auth/AuthStatus";
import { knowpostService } from "@/services/knowpostService";
import { discoveryService } from "@/services/discoveryService";
import type { FeedItem } from "@/types/knowpost";
import type { Category, RankItem } from "@/types/rank";
import styles from "./HomePage.module.css";

type CardItem = FeedItem & {
  commentCount?: number;
  fromCategory?: boolean;
};

const HomePage = () => {
  const [items, setItems] = useState<CardItem[]>([]);
  const [categories, setCategories] = useState<Category[]>([]);
  const [rank, setRank] = useState<RankItem[]>([]);
  const [activeCategory, setActiveCategory] = useState<number | null>(null);
  const [loading, setLoading] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const run = async () => {
      const [categoryResult, rankResult] = await Promise.allSettled([
        discoveryService.categories(),
        discoveryService.hotRank(8)
      ]);
      if (cancelled) return;
      if (categoryResult.status === "fulfilled") {
        setCategories(categoryResult.value ?? []);
      }
      if (rankResult.status === "fulfilled") {
        setRank(rankResult.value ?? []);
      }
    };
    void run();
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    let cancelled = false;
    const run = async () => {
      setLoading(true);
      setError(null);
      try {
        if (activeCategory == null) {
          const resp = await knowpostService.feed(1, 20);
          if (!cancelled) setItems(resp.items ?? []);
        } else {
          const resp = await discoveryService.categoryPosts(activeCategory, 1, 20);
          if (!cancelled) {
            setItems((resp.items ?? []).map(post => ({
              id: post.postId,
              title: post.title,
              description: post.description ?? "",
              coverImage: post.coverImage ?? undefined,
              tags: [],
              authorNickname: post.authorNickname ?? "同行用户",
              authorAvatar: post.authorAvatar,
              commentCount: post.commentCount ?? 0,
              fromCategory: true
            })));
          }
        }
      } catch (err) {
        const msg = err instanceof Error ? err.message : "加载失败";
        if (!cancelled) setError(msg);
      } finally {
        if (!cancelled) setLoading(false);
      }
    };
    void run();
    return () => {
      cancelled = true;
    };
  }, [activeCategory]);

  return (
    <AppLayout
      header={
        <MainHeader
          headline="同行 · 户外见闻"
          rightSlot={<AuthStatus />}
        />
      }
    >
      {error ? <div>{error}</div> : null}

      <div className={styles.categoryBar}>
        <button
          type="button"
          className={activeCategory == null ? styles.categoryChipActive : styles.categoryChip}
          onClick={() => setActiveCategory(null)}
        >
          全部
        </button>
        {categories.map(category => (
          <button
            key={category.id}
            type="button"
            className={activeCategory === category.id ? styles.categoryChipActive : styles.categoryChip}
            onClick={() => setActiveCategory(category.id)}
          >
            {category.name}
          </button>
        ))}
      </div>

      {rank.length ? (
        <section className={styles.rankSection}>
          <div className={styles.rankHead}>
            <h2>热门榜</h2>
            <span>点赞 ×3 · 收藏 ×5 · 评论 ×8，每小时衰减</span>
          </div>
          <div className={styles.rankGrid}>
            {rank.slice(0, 6).map(item => (
              <Link key={item.postId} to={`/post/${item.postId}`} className={styles.rankItem}>
                <span className={styles.rankNo}>{item.rank}</span>
                <span className={styles.rankMain}>
                  <span className={styles.rankTitle}>{item.title}</span>
                  <span className={styles.rankAuthor}>{item.authorNickname ?? "同行用户"}</span>
                </span>
                <span className={styles.rankHeat}>{Math.round(item.heat)}°</span>
              </Link>
            ))}
          </div>
        </section>
      ) : null}

      <div className={styles.masonry}>
        {items.map(item => (
          <div key={item.id} className={styles.masonryItem}>
            <CourseCard
              id={item.id}
              title={item.title}
              summary={item.description ?? ""}
              tags={item.tags ?? []}
              authorTags={(() => {
                try {
                  return item.tagJson ? (JSON.parse(item.tagJson) as unknown[]).filter((t) => typeof t === "string") as string[] : [];
                } catch {
                  return [];
                }
              })()}
              teacher={{ name: item.authorNickname, avatarUrl: item.authorAvatar ?? item.authorAvator }}
              coverImage={item.coverImage}
              to={`/post/${item.id}`}
              footerExtra={
                item.fromCategory
                  ? <span className={styles.categoryMeta}>💬 {item.commentCount ?? 0} 条评论</span>
                  : <LikeFavBar
                      entityId={item.id}
                      compact
                      initialCounts={{ like: item.likeCount ?? 0, fav: item.favoriteCount ?? 0 }}
                      initialState={{ liked: item.liked, faved: item.faved }}
                    />
              }
            />
          </div>
        ))}
        {loading ? <div className={styles.masonryItem}><div>加载中…</div></div> : null}
        {!loading && items.length === 0 ? (
          <div className={styles.masonryItem}><div>暂无内容</div></div>
        ) : null}
      </div>
    </AppLayout>
  );
};

export default HomePage;
