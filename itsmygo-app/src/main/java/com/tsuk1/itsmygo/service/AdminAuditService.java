package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.pojo.vo.AdminAuditView;
import com.tsuk1.itsmygo.pojo.dto.PageResponse;
import com.tsuk1.itsmygo.pojo.entity.AdminAuditLog;

import java.time.LocalDate;

public interface AdminAuditService {

    void record(AdminAuditLog log);

    PageResponse<AdminAuditView> page(int page, int size, String keyword, String action,
                                      String result, LocalDate dateFrom, LocalDate dateTo);
}
