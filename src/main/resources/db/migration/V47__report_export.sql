-- 数据报表导出（2026-11-30，M-report）
-- 1) 新增报表权限码：超管 / 运营 / 财务可看可导，客服不给
-- 2) 补报表查询索引：管理端全平台按时间聚合，现有索引都带 merchant_id 前缀

INSERT INTO permissions (code, name, module, type) VALUES
('admin:report:view', '报表查看', 'report', 'API'),
('admin:report:export', '报表导出', 'report', 'API');

-- SUPER_ADMIN：全部权限
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON r.code = 'SUPER_ADMIN'
WHERE p.code IN ('admin:report:view', 'admin:report:export');

-- OPERATOR（运营）：经营报表属于日常运营职责
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON r.code = 'OPERATOR'
WHERE p.code IN ('admin:report:view', 'admin:report:export');

-- FINANCE（财务）：对账与复盘需要导出
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON r.code = 'FINANCE'
WHERE p.code IN ('admin:report:view', 'admin:report:export');

-- CUSTOMER_SERVICE（客服）不分配报表权限。

ALTER TABLE orders
    ADD KEY idx_orders_paid_at (paid_at),
    ADD KEY idx_orders_created_at (created_at);

ALTER TABLE after_sales
    ADD KEY idx_after_sale_refunded (refunded_at),
    ADD KEY idx_after_sale_created (created_at);
