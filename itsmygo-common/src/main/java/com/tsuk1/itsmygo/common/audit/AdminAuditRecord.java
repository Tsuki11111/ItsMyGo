package com.tsuk1.itsmygo.common.audit;

import java.time.LocalDateTime;

/** 管理端审计记录（common 侧数据载体，由 platform 侧的 AdminAuditRecorder 落库）。 */
public record AdminAuditRecord(
        Long actorUserId,
        String actorUsername,
        String action,
        String targetType,
        Long targetId,
        String summary,
        String result,
        String errorMessage,
        String ip,
        String userAgent,
        String traceId,
        String detail,
        LocalDateTime createdAt) {
}
