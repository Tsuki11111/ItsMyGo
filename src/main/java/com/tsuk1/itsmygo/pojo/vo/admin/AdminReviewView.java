package com.tsuk1.itsmygo.pojo.vo.admin;

import java.time.LocalDateTime;

/** 管理端评价列表项 */
public record AdminReviewView(
        Long id,
        Long userId,
        String userNickname,
        Long merchantId,
        String merchantName,
        Long productId,
        String productName,
        Integer rating,
        String content,
        Integer status,
        LocalDateTime createdAt
) {
}
