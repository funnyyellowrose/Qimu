package com.echocyan.qimu.article.service.impl;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.echocyan.qimu.article.entity.Category;
import com.echocyan.qimu.article.mapper.CategoryMapper;
import com.echocyan.qimu.article.service.CategoryService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 文章分类字典服务实现类。
 */
@Service
public class CategoryServiceImpl extends ServiceImpl<CategoryMapper, Category> implements CategoryService {

    @Override
    public List<Category> listInOrder() {
        return lambdaQuery().eq(Category::getEnabled,true).orderByAsc(Category::getSort).orderByAsc(Category::getId).list();
    }
}
