package com.tsuk1.itsmygo.service.category.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.RedisCacheHelper;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryNode;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryRequest;
import com.tsuk1.itsmygo.pojo.entity.category.Category;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.mapper.category.CategoryMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.service.category.CategoryService;
import com.tsuk1.itsmygo.common.constants.CategoryConstants;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class CategoryServiceImpl implements CategoryService {

    private final CategoryMapper categoryMapper;
    private final ProductMapper productMapper;
    private final RedisCacheHelper cacheHelper;

    public CategoryServiceImpl(CategoryMapper categoryMapper, ProductMapper productMapper,
                               RedisCacheHelper cacheHelper) {
        this.categoryMapper = categoryMapper;
        this.productMapper = productMapper;
        this.cacheHelper = cacheHelper;
    }

    /**
     * 顾客端那份走缓存（匿名可访问、流量最大）；**管理端那份不缓存** ——
     * 管理员操作本来就少，缓存只会让「改完看不到自己改的」变成困惑。
     */
    @Override
    public List<CategoryNode> tree(boolean onlyEnabled) {
        if (!onlyEnabled) {
            return buildTree(false);
        }
        // 用数组而不是 List 收缓存：Class<T> 传不了泛型，数组能绕开
        CategoryNode[] cached = cacheHelper.getOrLoad(CategoryConstants.TREE_CACHE_KEY, CategoryConstants.TREE_CACHE_TTL,
                CategoryNode[].class,
                () -> buildTree(true).toArray(new CategoryNode[0]));
        return List.of(cached);
    }

    /** 一次查全表再在内存里组树，避免按层递归查库 */
    private List<CategoryNode> buildTree(boolean onlyEnabled) {
        List<Category> all = categoryMapper.selectList(Wrappers.<Category>lambdaQuery()
                .eq(onlyEnabled, Category::getStatus, 1)
                .orderByAsc(Category::getSort)
                .orderByAsc(Category::getId));

        Map<Long, List<Category>> byParent = all.stream()
                .collect(Collectors.groupingBy(Category::getParentId));

        return buildNodes(CategoryConstants.TOP_LEVEL, byParent);
    }

    private List<CategoryNode> buildNodes(Long parentId, Map<Long, List<Category>> byParent) {
        return byParent.getOrDefault(parentId, List.of()).stream()
                .map(c -> new CategoryNode(c.getId(), c.getParentId(), c.getName(), c.getSort(), c.getStatus(),
                        buildNodes(c.getId(), byParent)))
                .toList();
    }

    @Override
    public Category create(CategoryRequest request) {
        Category category = new Category();
        apply(category, request);
        categoryMapper.insert(category);
        cacheHelper.evict(CategoryConstants.TREE_CACHE_KEY);
        return category;
    }

    @Override
    public Category update(Long id, CategoryRequest request) {
        Category category = requireExists(id);
        apply(category, request);
        if (id.equals(category.getParentId())) {
            throw new BizException(ResultCode.BAD_REQUEST, "不能把自己设为父分类");
        }
        categoryMapper.updateById(category);
        cacheHelper.evict(CategoryConstants.TREE_CACHE_KEY);
        return category;
    }

    @Override
    public void delete(Long id) {
        requireExists(id);

        boolean hasChildren = categoryMapper.exists(
                Wrappers.<Category>lambdaQuery().eq(Category::getParentId, id));
        if (hasChildren) {
            throw new BizException(ResultCode.BAD_REQUEST, "该分类下还有子分类，请先处理");
        }

        boolean hasProducts = productMapper.exists(
                Wrappers.<Product>lambdaQuery().eq(Product::getCategoryId, id));
        if (hasProducts) {
            throw new BizException(ResultCode.BAD_REQUEST, "该分类下还有商品，请先处理");
        }

        categoryMapper.deleteById(id);
        cacheHelper.evict(CategoryConstants.TREE_CACHE_KEY);
    }

    private void apply(Category category, CategoryRequest request) {
        Long parentId = request.parentId() == null ? CategoryConstants.TOP_LEVEL : request.parentId();
        if (parentId != CategoryConstants.TOP_LEVEL) {
            requireExists(parentId);
        }
        category.setParentId(parentId);
        category.setName(request.name());
        category.setSort(request.sort() == null ? 0 : request.sort());
        category.setStatus(Boolean.FALSE.equals(request.enabled()) ? 0 : 1);
    }

    private Category requireExists(Long id) {
        Category category = categoryMapper.selectById(id);
        if (category == null) {
            throw new BizException(ResultCode.NOT_FOUND, "分类不存在");
        }
        return category;
    }
}
