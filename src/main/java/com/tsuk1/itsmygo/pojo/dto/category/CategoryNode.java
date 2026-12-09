package com.tsuk1.itsmygo.pojo.dto.category;

import java.util.List;

public record CategoryNode(
        Long id,
        Long parentId,
        String name,
        Integer sort,
        Integer status,
        List<CategoryNode> children
) {
}
