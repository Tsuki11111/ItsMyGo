-- 活动支持无限期：结束时间允许为空。
-- end_at 为 NULL 表示从 start_at 起长期有效，直到管理端手动结束（status = 2）。
ALTER TABLE activities
    MODIFY COLUMN end_at DATETIME NULL COMMENT '结束时间；NULL 表示无限期';
