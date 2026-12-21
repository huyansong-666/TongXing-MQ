package com.tongji.category.model;

import lombok.Data;

import java.time.Instant;

/**
 * 分类下的知文卡片。
 */
@Data
public class CategoryPostView {

    private Long id;
    private String title;
    private String description;
    private String imgUrls;
    private Integer commentCount;
    private String authorNickname;
    private String authorAvatar;
    private Instant publishTime;
}
