-- 催发货 / 催退款改为免确认：升级前遗留的待确认草稿统一作废。
-- 新流程在 prepare 内校验通过后立即发送平台通知，动作直接落 SUCCEEDED / FAILED，
-- 不再产生 PENDING_CONFIRM；旧的确认接口只作为异常场景兼容入口保留。
UPDATE agent_actions
SET status        = 'CANCELLED',
    error_message = '催办已改为免确认直接通知商家，原草稿作废',
    updated_at    = NOW()
WHERE type IN ('URGE_SHIPMENT', 'URGE_REFUND')
  AND status = 'PENDING_CONFIRM';
