package com.tsuk1.itsmygo.service.admin;

import com.tsuk1.itsmygo.pojo.vo.admin.AdminAuditView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.entity.admin.AdminAuditLog;

import java.time.LocalDate;

public interface AdminAuditService {

    void record(AdminAuditLog log);

    PageResponse<AdminAuditView> page(int page, int size, String keyword, String action,
                                      String result, LocalDate dateFrom, LocalDate dateTo);
}
