package com.tongji.category.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.category.api.dto.CategoryPostResponse;
import com.tongji.category.mapper.CategoryMapper;
import com.tongji.category.model.Category;
import com.tongji.category.model.CategoryPostView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 分类服务：分类列表 + 分类下知文分页。
 *
 * <p>分类数据由初始化脚本内置（见 db/schema.sql），没有开放写接口——
 * 在没有角色模型之前，开放“任何人都能建分类”只会制造脏数据。</p>
 */
@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryMapper categoryMapper;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public List<Category> listAll() {
        return categoryMapper.listAll();
    }

    @Transactional(readOnly = true)
    public CategoryPostResponse.Page listPosts(long tagId, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 50);
        int offset = (safePage - 1) * safeSize;

        List<CategoryPostView> rows = categoryMapper.listPosts(tagId, safeSize, offset);
        long total = categoryMapper.countPosts(tagId);
        List<CategoryPostResponse> items = rows.stream()
                .map(row -> new CategoryPostResponse(
                        String.valueOf(row.getId()),
                        row.getTitle(),
                        row.getDescription(),
                        firstImage(row.getImgUrls()),
                        row.getAuthorNickname(),
                        row.getAuthorAvatar(),
                        row.getCommentCount(),
                        row.getPublishTime()))
                .toList();
        return new CategoryPostResponse.Page(items, safePage, safeSize, total,
                (long) offset + items.size() < total);
    }

    private String firstImage(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            List<String> images = objectMapper.readValue(json, new TypeReference<>() {
            });
            return images.isEmpty() ? null : images.get(0);
        } catch (Exception e) {
            return null;
        }
    }
}
