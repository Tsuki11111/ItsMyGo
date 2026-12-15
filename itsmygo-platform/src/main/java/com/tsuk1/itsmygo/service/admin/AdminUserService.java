package com.tsuk1.itsmygo.service.admin;

import com.tsuk1.itsmygo.pojo.vo.admin.AdminUserView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;

public interface AdminUserService {

    PageResponse<AdminUserView> page(int page, int size, String keyword, String role,
                                     Integer status);

    void disable(Long actorId, Long userId);

    void enable(Long actorId, Long userId);
}
