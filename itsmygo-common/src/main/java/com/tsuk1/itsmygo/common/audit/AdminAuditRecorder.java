package com.tsuk1.itsmygo.common.audit;

/** 管理端审计写入端口；由 platform 模块实现落库，避免 common 反向依赖业务模块。 */
public interface AdminAuditRecorder {

    void record(AdminAuditRecord record);
}
