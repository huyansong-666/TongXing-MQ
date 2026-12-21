package com.tongji.rank.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostFeedRow;
import com.tongji.rank.RankProperties;
import com.tongji.rank.api.dto.RankItemResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RankingServiceTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ZSetOperations<String, String> zSetOperations;
    @Mock
    private KnowPostMapper knowPostMapper;

    private RankProperties properties;
    private RankingService rankingService;

    @BeforeEach
    void setUp() {
        properties = new RankProperties();
        rankingService = new RankingService(redis, knowPostMapper, properties, new ObjectMapper());
    }

    @Test
    void addHeatShouldUseMetricWeight() {
        when(redis.opsForZSet()).thenReturn(zSetOperations);

        rankingService.addHeat(100L, "like");
        rankingService.addHeat(100L, "fav");
        rankingService.addHeat(100L, "comment");

        verify(zSetOperations).incrementScore("rank:post:hot", "100", 3.0);
        verify(zSetOperations).incrementScore("rank:post:hot", "100", 5.0);
        verify(zSetOperations).incrementScore("rank:post:hot", "100", 8.0);
    }

    @Test
    void unknownMetricShouldNotTouchRedis() {
        rankingService.addHeat(100L, "view");

        verify(redis, never()).opsForZSet();
    }

    @Test
    void topShouldKeepZSetOrderAndSkipDeletedPosts() {
        Set<ZSetOperations.TypedTuple<String>> tuples = new LinkedHashSet<>();
        tuples.add(new DefaultTypedTuple<>("1", 30.0));
        tuples.add(new DefaultTypedTuple<>("2", 20.0));
        tuples.add(new DefaultTypedTuple<>("3", 10.0));
        when(redis.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.reverseRangeWithScores("rank:post:hot", 0, 2)).thenReturn(tuples);

        KnowPostFeedRow row1 = row(1L, "第一篇", 3);
        KnowPostFeedRow row2 = row(2L, "第二篇", 5);
        // 3 号帖子已删除，查询结果里没有它
        when(knowPostMapper.listFeedByIds(List.of(1L, 2L, 3L))).thenReturn(List.of(row1, row2));

        List<RankItemResponse> items = rankingService.top(3);

        assertThat(items).hasSize(2);
        assertThat(items.get(0).postId()).isEqualTo("1");
        assertThat(items.get(0).rank()).isEqualTo(1);
        assertThat(items.get(0).heat()).isEqualTo(30.0);
        assertThat(items.get(1).postId()).isEqualTo("2");
        assertThat(items.get(1).rank()).isEqualTo(2);
    }

    @Test
    void redisFailureShouldNotBreakBusinessCall() {
        when(redis.opsForZSet()).thenThrow(new RuntimeException("redis down"));

        // 不抛异常：热度是旁路，不能影响点赞/评论
        rankingService.addHeat(100L, "like");
    }

    private KnowPostFeedRow row(long id, String title, int comments) {
        KnowPostFeedRow row = new KnowPostFeedRow();
        row.setId(id);
        row.setTitle(title);
        row.setCommentCount(comments);
        row.setImgUrls("[\"https://img/1.png\"]");
        row.setAuthorNickname("作者" + id);
        return row;
    }
}
