package com.tongji.category.model;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 内容分类。
 */
@Data
public class Category {

    private Long id;
    private String name;
    private Integer sortOrder;
    private LocalDateTime createdAt;
}
