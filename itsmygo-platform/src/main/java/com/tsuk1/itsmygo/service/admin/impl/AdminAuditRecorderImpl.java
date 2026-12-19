package com.tsuk1.itsmygo.service.admin.impl;

import com.tsuk1.itsmygo.common.audit.AdminAuditRecord;
import com.tsuk1.itsmygo.common.audit.AdminAuditRecorder;
import com.tsuk1.itsmygo.pojo.entity.admin.AdminAuditLog;
import com.tsuk1.itsmygo.service.admin.AdminAuditService;
import org.springframework.stereotype.Service;

/** 实现 common 侧审计写入端口：转成实体后交给 AdminAuditService 落库。 */
@Service
public class AdminAuditRecorderImpl implements AdminAuditRecorder {

    private final AdminAuditService auditService;

    public AdminAuditRecorderImpl(AdminAuditService auditService) {
        this.auditService = auditService;
    }

    @Override
    public void record(AdminAuditRecord record) {
        AdminAuditLog log = new AdminAuditLog();
        log.setActorUserId(record.actorUserId());
        log.setActorUsername(record.actorUsername());
        log.setAction(record.action());
        log.setTargetType(record.targetType());
        log.setTargetId(record.targetId());
        log.setSummary(record.summary());
        log.setResult(record.result());
        log.setErrorMessage(record.errorMessage());
        log.setIp(record.ip());
        log.setUserAgent(record.userAgent());
        log.setTraceId(record.traceId());
        log.setDetail(record.detail());
        log.setCreatedAt(record.createdAt());
        auditService.record(log);
    }
}
