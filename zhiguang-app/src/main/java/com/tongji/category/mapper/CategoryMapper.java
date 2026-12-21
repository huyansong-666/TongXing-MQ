package com.tongji.category.mapper;

import com.tongji.category.model.Category;
import com.tongji.category.model.CategoryPostView;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface CategoryMapper {

    List<Category> listAll();

    List<CategoryPostView> listPosts(@Param("tagId") long tagId,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);

    long countPosts(@Param("tagId") long tagId);
}
