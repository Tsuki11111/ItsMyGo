package com.tsuk1.itsmygo.service.footprint;

import com.tsuk1.itsmygo.pojo.vo.footprint.FootprintView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;

/** 浏览足迹：按商品去重，每个用户只保留最近 100 条 */
public interface FootprintService {

    void record(Long userId, Long productId);

    PageResponse<FootprintView> page(Long userId, int page, int size);

    void clear(Long userId);
}
