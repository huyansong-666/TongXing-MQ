package com.tongji.category.api;

import com.tongji.category.api.dto.CategoryPostResponse;
import com.tongji.category.model.Category;
import com.tongji.category.service.CategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 分类接口（公开）。
 */
@RestController
@RequiredArgsConstructor
public class CategoryController {

    private final CategoryService categoryService;

    @GetMapping("/api/v1/categories")
    public List<Category> list() {
        return categoryService.listAll();
    }

    @GetMapping("/api/v1/categories/{id}/knowposts")
    public CategoryPostResponse.Page posts(@PathVariable("id") long id,
                                           @RequestParam(value = "page", defaultValue = "1") int page,
                                           @RequestParam(value = "size", defaultValue = "20") int size) {
        return categoryService.listPosts(id, page, size);
    }
}
