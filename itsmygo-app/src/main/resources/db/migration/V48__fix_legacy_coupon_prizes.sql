-- 修复历史券类抽奖奖项被当成实物的问题（2026-12-06）
--
-- 背景：V44 给 lottery_prizes 加 prize_type 时默认 'PHYSICAL'，而「5 元无门槛券」
-- 等券类旧奖项没有回填类型（部分后来手工绑了 coupon_id 也没改类型）。抽中这些
-- 奖品时走实物分支，生成领取单、要求填收货地址。代码本身按 prize_type 分支，
-- 这里只修数据。
--
-- 判定证据（只在证据明确时改）：
--   1) 已绑定平台券模板的旧实物奖项；
--   2) 未绑定、但名称与某张平台券模板完全同名的旧实物奖项（按同名补绑）。
-- 已经产生「已发货」领取单的奖项说明奖品确实按实物履约过，这类保持原样，
-- 避免同一笔中奖既发了实物又补发券。

-- 1) 已绑定券模板的旧奖项：只改类型
UPDATE lottery_prizes p
SET p.prize_type = 'COUPON'
WHERE p.prize_type = 'PHYSICAL'
  AND p.coupon_id IS NOT NULL
  AND NOT EXISTS (SELECT 1
                  FROM lottery_prize_claims c
                  WHERE c.prize_id = p.id
                    AND c.status = 'SHIPPED');

-- 2) 名称与平台券模板同名的旧奖项：补绑同名券并改类型
UPDATE lottery_prizes p
    JOIN (SELECT name, MIN(id) AS coupon_id
          FROM coupons
          WHERE merchant_id IS NULL
          GROUP BY name) c ON c.name = p.name
SET p.prize_type = 'COUPON',
    p.coupon_id  = c.coupon_id
WHERE p.prize_type = 'PHYSICAL'
  AND p.coupon_id IS NULL
  AND NOT EXISTS (SELECT 1
                  FROM lottery_prize_claims c2
                  WHERE c2.prize_id = p.id
                    AND c2.status = 'SHIPPED');

-- 3) 给历史中奖记录补发对应的券（同一条抽奖记录只补一次）
INSERT INTO user_coupons
(user_id, coupon_id, source, source_id, merchant_id, coupon_name,
 discount_type, threshold_amount, discount_amount, discount_rate,
 valid_from, valid_to, status)
SELECT r.user_id, p.coupon_id, 'LOTTERY', r.id, c.merchant_id, c.name,
       c.discount_type, c.threshold_amount, c.discount_amount, c.discount_rate,
       c.valid_from, c.valid_to, 'UNUSED'
FROM lottery_draw_records r
         JOIN lottery_prizes p ON p.id = r.prize_id
         JOIN coupons c ON c.id = p.coupon_id
         LEFT JOIN user_coupons uc
                   ON uc.user_id = r.user_id
                       AND uc.coupon_id = p.coupon_id
                       AND uc.source = 'LOTTERY'
                       AND uc.source_id = r.id
WHERE r.result = 'WIN'
  AND p.prize_type = 'COUPON'
  AND uc.id IS NULL;

-- 4) 这些券类奖项不再走实物履约，清掉尚未发货的领取单
DELETE c
FROM lottery_prize_claims c
         JOIN lottery_prizes p ON p.id = c.prize_id
WHERE p.prize_type = 'COUPON'
  AND c.status <> 'SHIPPED';
