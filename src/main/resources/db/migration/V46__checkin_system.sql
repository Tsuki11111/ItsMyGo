-- 签到系统与招财树宝箱（2026-11-30，architecture D48–D51）
--
-- 1) 优惠券支持折扣类型与内部券可见性；
-- 2) 抽奖记录增加 draw_no，支持同一天多次抽奖（签到宝箱发额外次数）；
-- 3) 签到记录、宝箱配置、宝箱奖励、宝箱领取记录；
-- 4) 预置 4 张内部券模板与默认 5 档宝箱配置；
-- 5) 签到管理权限码。

ALTER TABLE coupons
    ADD COLUMN discount_type VARCHAR(16) NOT NULL DEFAULT 'AMOUNT'
        COMMENT 'AMOUNT 满减 / RATE 折扣' AFTER name,
    ADD COLUMN discount_rate DECIMAL(4, 2) NULL
        COMMENT '折扣率，如 0.70 表示 7 折；仅 RATE 有效' AFTER discount_amount,
    ADD COLUMN visible TINYINT NOT NULL DEFAULT 1
        COMMENT '1 领券中心展示 / 0 内部券' AFTER status;

ALTER TABLE user_coupons
    ADD COLUMN discount_type VARCHAR(16) NOT NULL DEFAULT 'AMOUNT'
        COMMENT 'AMOUNT 满减 / RATE 折扣（领取时快照）' AFTER coupon_name,
    ADD COLUMN discount_rate DECIMAL(4, 2) NULL
        COMMENT '折扣率快照' AFTER discount_amount;

CREATE TABLE user_lottery_chances
(
    user_id    BIGINT   NOT NULL COMMENT '用户 ID',
    balance    INT      NOT NULL DEFAULT 0 COMMENT '剩余额外抽奖次数',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '用户额外抽奖次数';

ALTER TABLE lottery_draw_records
    ADD COLUMN draw_no INT NOT NULL DEFAULT 1
        COMMENT '当天第几次抽奖，1 为基础机会' AFTER draw_date;

ALTER TABLE lottery_draw_records
    DROP INDEX uk_activity_user_day,
    ADD UNIQUE KEY uk_activity_user_day_no (activity_id, user_id, draw_date, draw_no);

CREATE TABLE checkin_records
(
    id         BIGINT   NOT NULL AUTO_INCREMENT,
    user_id    BIGINT   NOT NULL COMMENT '用户 ID',
    sign_date  DATE     NOT NULL COMMENT '签到日期',
    energy     INT      NOT NULL COMMENT '当次签到获得的能量（工作日 10 / 周末 20）',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_date (user_id, sign_date)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '签到记录';

CREATE TABLE checkin_chests
(
    id               BIGINT   NOT NULL AUTO_INCREMENT,
    level            INT      NOT NULL COMMENT '宝箱档位 1-5',
    energy_threshold INT      NOT NULL COMMENT '解锁所需本月能量',
    enabled          TINYINT  NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_level (level)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '签到宝箱配置';

CREATE TABLE checkin_chest_rewards
(
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    chest_id    BIGINT      NOT NULL COMMENT '宝箱配置 ID',
    reward_type VARCHAR(32) NOT NULL COMMENT 'COUPON 优惠券 / LOTTERY_CHANCE 抽奖机会',
    coupon_id   BIGINT      NULL COMMENT 'reward_type = COUPON 时的券模板 ID',
    amount      INT         NOT NULL DEFAULT 1 COMMENT '券张数或抽奖次数',
    PRIMARY KEY (id),
    KEY idx_chest (chest_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '签到宝箱奖励';

CREATE TABLE checkin_chest_claims
(
    id          BIGINT   NOT NULL AUTO_INCREMENT,
    user_id     BIGINT   NOT NULL COMMENT '用户 ID',
    claim_month CHAR(7)  NOT NULL COMMENT '所属月份 yyyy-MM',
    chest_id    BIGINT   NOT NULL COMMENT '宝箱配置 ID',
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_month_chest (user_id, claim_month, chest_id),
    KEY idx_user_month (user_id, claim_month)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT = '签到宝箱领取记录';

-- 预置内部券模板：只在签到宝箱里发放，不出现在领券中心（visible = 0）
INSERT INTO coupons (merchant_id, name, discount_type, threshold_amount, discount_amount,
                     discount_rate, total_count, claimed_count, valid_from, valid_to, status, visible)
VALUES (NULL, '签到满100减10券', 'AMOUNT', 100.00, 10.00, NULL, 1000, 0,
        '2020-01-01 00:00:00', '2099-12-31 23:59:59', 1, 0);
SET @checkin_coupon_50 = LAST_INSERT_ID();

INSERT INTO coupons (merchant_id, name, discount_type, threshold_amount, discount_amount,
                     discount_rate, total_count, claimed_count, valid_from, valid_to, status, visible)
VALUES (NULL, '签到满300减50券', 'AMOUNT', 300.00, 50.00, NULL, 1000, 0,
        '2020-01-01 00:00:00', '2099-12-31 23:59:59', 1, 0);
SET @checkin_coupon_150 = LAST_INSERT_ID();

INSERT INTO coupons (merchant_id, name, discount_type, threshold_amount, discount_amount,
                     discount_rate, total_count, claimed_count, valid_from, valid_to, status, visible)
VALUES (NULL, '签到7折券', 'RATE', 0.00, 0.00, 0.70, 1000, 0,
        '2020-01-01 00:00:00', '2099-12-31 23:59:59', 1, 0);
SET @checkin_coupon_200 = LAST_INSERT_ID();

INSERT INTO coupons (merchant_id, name, discount_type, threshold_amount, discount_amount,
                     discount_rate, total_count, claimed_count, valid_from, valid_to, status, visible)
VALUES (NULL, '签到50元无门槛券', 'AMOUNT', 0.00, 50.00, NULL, 1000, 0,
        '2020-01-01 00:00:00', '2099-12-31 23:59:59', 1, 0);
SET @checkin_coupon_300 = LAST_INSERT_ID();

-- 默认 5 档宝箱：能量门槛与默认奖励见 requirements §2.17
INSERT INTO checkin_chests (level, energy_threshold) VALUES (1, 50);
SET @checkin_chest_1 = LAST_INSERT_ID();
INSERT INTO checkin_chests (level, energy_threshold) VALUES (2, 100);
SET @checkin_chest_2 = LAST_INSERT_ID();
INSERT INTO checkin_chests (level, energy_threshold) VALUES (3, 150);
SET @checkin_chest_3 = LAST_INSERT_ID();
INSERT INTO checkin_chests (level, energy_threshold) VALUES (4, 200);
SET @checkin_chest_4 = LAST_INSERT_ID();
INSERT INTO checkin_chests (level, energy_threshold) VALUES (5, 300);
SET @checkin_chest_5 = LAST_INSERT_ID();

INSERT INTO checkin_chest_rewards (chest_id, reward_type, coupon_id, amount)
VALUES (@checkin_chest_1, 'COUPON', @checkin_coupon_50, 1),
       (@checkin_chest_2, 'LOTTERY_CHANCE', NULL, 1),
       (@checkin_chest_3, 'COUPON', @checkin_coupon_150, 1),
       (@checkin_chest_3, 'LOTTERY_CHANCE', NULL, 1),
       (@checkin_chest_4, 'COUPON', @checkin_coupon_200, 1),
       (@checkin_chest_5, 'LOTTERY_CHANCE', NULL, 3),
       (@checkin_chest_5, 'COUPON', @checkin_coupon_300, 1);

-- 签到管理权限码（与 V43 活动权限同样的映射）
INSERT INTO permissions (code, name, module, type) VALUES
('admin:checkin:view', '签到查看', 'checkin', 'API'),
('admin:checkin:manage', '签到管理', 'checkin', 'API');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON r.code = 'SUPER_ADMIN'
WHERE p.code IN ('admin:checkin:view', 'admin:checkin:manage');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON r.code = 'OPERATOR'
WHERE p.code IN ('admin:checkin:view', 'admin:checkin:manage');
