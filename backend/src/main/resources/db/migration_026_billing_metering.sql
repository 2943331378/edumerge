-- ═══════════════════════════════════════════════════════════
-- migration_026_billing_metering.sql
-- 商业化 Phase A（电表）+ Phase B（权益）数据层
--
-- 设计要点：
-- 1. usage_events 是**成本流水**，故意不加 users 外键——用户注销不应抹掉成本审计记录。
-- 2. 权益（user_entitlements）落 MySQL，Redis 只做 60s 缓存；v1 把额度写 Redis 导致清库即丢。
-- 3. cost_micros 单位是「百万分之一元」（整数），避免浮点误差；1000000 = ¥1.00。
-- 4. credits 记录预扣的权重，用于与 token 实算成本对账（权重 vs 真账单的偏差率）。
-- 幂等：可重复执行
-- ═══════════════════════════════════════════════════════════

-- ===== 1. 成本明细（Phase A 核心）=====
CREATE TABLE IF NOT EXISTS usage_events (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id           BIGINT       NOT NULL COMMENT '用户ID',
    action            VARCHAR(32)  NOT NULL COMMENT 'QuotaKind：CHAT/QUIZ_GEN/LECTURE_GEN...',
    doc_id            BIGINT       NULL     COMMENT '关联文档ID（可为空）',
    model             VARCHAR(64)  NULL     COMMENT '实际调用的模型名',
    prompt_tokens     INT          NOT NULL DEFAULT 0 COMMENT '输入 token',
    completion_tokens INT          NOT NULL DEFAULT 0 COMMENT '输出 token',
    cost_micros       BIGINT       NOT NULL DEFAULT 0 COMMENT '成本（百万分之一元，1000000=¥1）',
    credits           INT          NOT NULL DEFAULT 0 COMMENT '本次预扣的权重',
    status            VARCHAR(16)  NOT NULL DEFAULT 'OK' COMMENT 'OK/FAILED（失败也消耗 token，必须记）',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_ue_user_time (user_id, created_at),
    INDEX idx_ue_action_time (action, created_at),
    INDEX idx_ue_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AI 成本流水（token 级明细，成本看板唯一数据源）';

-- ===== 2. 套餐定义（Phase B）=====
CREATE TABLE IF NOT EXISTS plans (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    code             VARCHAR(32)  NOT NULL COMMENT 'FREE/PRO_MONTH/PRO_QUARTER/PRO_YEAR/SPRINT_6M',
    name             VARCHAR(64)  NOT NULL,
    price_cent       INT          NOT NULL DEFAULT 0 COMMENT '价格（分）',
    duration_days    INT          NOT NULL DEFAULT 0 COMMENT '0=免费档',
    daily_credits    INT          NOT NULL DEFAULT 0 COMMENT '每日额度（credits）',
    max_docs         INT          NOT NULL DEFAULT 0 COMMENT '活跃文档上限',
    entitlements_json JSON        NULL     COMMENT '能力开关：{"lecture":true,"slides":true}',
    status           VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    sort_order       INT          NOT NULL DEFAULT 0,
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_plan_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='套餐定义';

-- ===== 3. 用户权益（Phase B）=====
CREATE TABLE IF NOT EXISTS user_entitlements (
    user_id    BIGINT      NOT NULL PRIMARY KEY,
    plan_code  VARCHAR(32) NOT NULL DEFAULT 'FREE',
    expire_at  DATETIME    NULL COMMENT 'NULL + FREE = 永久免费；付费档到期即降级',
    source     VARCHAR(32) NULL COMMENT 'PURCHASE/REDEEM/TRIAL/GIFT/ADMIN',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_ue_plan_expire (plan_code, expire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='用户权益（财务数据，必须落库，禁止只存 Redis）';

-- ===== 4. 预置套餐（幂等）=====
INSERT INTO plans (code, name, price_cent, duration_days, daily_credits, max_docs, entitlements_json, status, sort_order)
VALUES
    ('FREE',        '体验版',   0,     0,   30,  8,  '{"lecture":false,"slides":false,"exam":true,"essay":true}', 'ACTIVE', 10),
    ('PRO_MONTH',   '进阶 Pro 月卡', 2900,  30,  200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 20),
    ('PRO_QUARTER', '进阶 Pro 季卡', 6900,  90,  200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 30),
    ('PRO_YEAR',    '进阶 Pro 年卡', 19900, 365, 200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 40)
ON DUPLICATE KEY UPDATE
    name = VALUES(name),
    price_cent = VALUES(price_cent),
    duration_days = VALUES(duration_days),
    daily_credits = VALUES(daily_credits),
    max_docs = VALUES(max_docs),
    entitlements_json = VALUES(entitlements_json),
    sort_order = VALUES(sort_order);
