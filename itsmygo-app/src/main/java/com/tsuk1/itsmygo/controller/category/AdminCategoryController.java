package com.tsuk1.itsmygo.controller.category;

import org.springframework.security.access.prepost.PreAuthorize;
import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.audit.AdminAudit;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryNode;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryRequest;
import com.tsuk1.itsmygo.pojo.entity.category.Category;
import com.tsuk1.itsmygo.service.category.CategoryService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 管理端：含停用分类，需 ADMIN */
@PreAuthorize("hasAuthority('admin:product:view')")
@RestController
@RequestMapping("/api/admin/categories")
public class AdminCategoryController {

    private final CategoryService categoryService;

    public AdminCategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public Result<List<CategoryNode>> tree() {
        return Result.ok(categoryService.tree(false));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PostMapping
    @AdminAudit(action = "CATEGORY_CREATE", label = "新增分类", targetType = "CATEGORY")
    public Result<Category> create(@Valid @RequestBody CategoryRequest request) {
        return Result.ok(categoryService.create(request));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PutMapping("/{id}")
    @AdminAudit(action = "CATEGORY_UPDATE", label = "修改分类", targetType = "CATEGORY")
    public Result<Category> update(@PathVariable Long id, @Valid @RequestBody CategoryRequest request) {
        return Result.ok(categoryService.update(id, request));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @DeleteMapping("/{id}")
    @AdminAudit(action = "CATEGORY_DELETE", label = "删除分类", targetType = "CATEGORY")
    public Result<Void> delete(@PathVariable Long id) {
        categoryService.delete(id);
        return Result.ok();
    }
}
