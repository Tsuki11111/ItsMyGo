package com.tsuk1.itsmygo.cache;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;
import com.tsuk1.itsmygo.common.constants.CategoryConstants;
import com.tsuk1.itsmygo.dto.CategoryNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.function.Supplier;

/** 顾客端分类树缓存：封装 key、TTL、数组反序列化与失效入口。 */
@Component
public class CategoryTreeCache {

    private final RedisCacheHelper cacheHelper;

    public CategoryTreeCache(RedisCacheHelper cacheHelper) {
        this.cacheHelper = cacheHelper;
    }

    public List<CategoryNode> getOrLoad(Supplier<List<CategoryNode>> loader) {
        // 用数组而不是 List 收缓存：Class<T> 传不了泛型，数组能绕开
        CategoryNode[] cached = cacheHelper.getOrLoad(CategoryConstants.TREE_CACHE_KEY,
                CategoryConstants.TREE_CACHE_TTL, CategoryNode[].class,
                () -> loader.get().toArray(new CategoryNode[0]));
        return List.of(cached);
    }

    public void evict() {
        cacheHelper.evict(CategoryConstants.TREE_CACHE_KEY);
    }
}
