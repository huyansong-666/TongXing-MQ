package com.tongji.rank.api;

import com.tongji.rank.api.dto.RankItemResponse;
import com.tongji.rank.service.RankingAdminService;
import com.tongji.rank.service.RankingService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 热度榜接口。
 */
@RestController
@RequiredArgsConstructor
public class RankingController {

    private final RankingService rankingService;
    private final RankingAdminService rankingAdminService;

    /**
     * 热门知文榜（公开）。
     */
    @GetMapping("/api/v1/rank/hot")
    public List<RankItemResponse> hot(@RequestParam(value = "limit", defaultValue = "20") int limit) {
        return rankingService.top(limit);
    }

    /**
     * 重建榜单（运维接口，需要登录）。
     */
    @PostMapping("/api/v1/admin/rank/rebuild")
    public Map<String, Object> rebuild(@RequestParam(value = "days", defaultValue = "30") int days,
                                       @RequestParam(value = "limit", defaultValue = "1000") int limit) {
        return Map.of("written", rankingAdminService.rebuild(days, limit));
    }
}
