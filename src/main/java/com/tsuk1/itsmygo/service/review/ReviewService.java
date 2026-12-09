package com.tsuk1.itsmygo.service.review;

import com.tsuk1.itsmygo.pojo.vo.admin.AdminReviewView;
import com.tsuk1.itsmygo.pojo.vo.review.MyReviewView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.review.ReviewRequest;
import com.tsuk1.itsmygo.pojo.dto.review.ReviewSummary;
import com.tsuk1.itsmygo.pojo.vo.review.ReviewView;

/** 商品评价 */
public interface ReviewService {

    void create(Long userId, ReviewRequest request);

    PageResponse<MyReviewView> mine(Long userId, int page, int size);

    /** 商品详情页公开评价，只返回未隐藏的；rating 为空表示全部 */
    PageResponse<ReviewView> productReviews(Long productId, int page, int size, Integer rating);

    ReviewSummary summary(Long productId);

    PageResponse<AdminReviewView> pageForAdmin(int page, int size, Boolean visible, String keyword);

    /** 平台可按商户筛选 */
    PageResponse<AdminReviewView> pageForAdmin(int page, int size, Boolean visible, String keyword,
                                               Long merchantId);

    void setVisible(Long reviewId, boolean visible);

    // ── 商家端 ──

    PageResponse<AdminReviewView> pageForMerchant(Long merchantId, int page, int size,
                                                  Boolean visible, String keyword);

    void setVisibleForMerchant(Long merchantId, Long reviewId, boolean visible);
}
