-- ═══════════════════════════════════════════════════════════
-- migration_027_redeem_codes.sql
-- 商业化 Phase B：兑换码
--
-- 为什么先做兑换码而不是支付：
-- 微信支付商户号需要营业执照，个人主体开不了；兑换码能在零资质的前提下验证
-- 「有人愿意为这个付钱」这一件事，且不需要回调验签、对账、退款流程。
--
-- 设计要点：
-- 1. redeem_codes 的 used_count 用 SQL 原子自增（WHERE used_count < max_uses），
--    并发兑换不会超发。
-- 2. redeem_records 上 (code, user_id) 唯一索引，保证同一用户同一码只能兑一次（幂等）。
-- 3. 两张表都不加 users 外键：兑换记录属财务数据，用户注销后仍需保留用于对账。
-- 幂等：可重复执行
-- ═══════════════════════════════════════════════════════════

CREATE TABLE IF NOT EXISTS redeem_codes (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    code          VARCHAR(32)  NOT NULL COMMENT '兑换码（大写，已剔除 0/O/1/I/L 等易混淆字符）',
    plan_code     VARCHAR(32)  NOT NULL COMMENT '兑换后授予的套餐，如 PRO_QUARTER',
    duration_days INT          NOT NULL COMMENT '赠送天数（与 plans.duration_days 解耦，可按批次定制）',
    max_uses      INT          NOT NULL DEFAULT 1 COMMENT '可兑换总次数',
    used_count    INT          NOT NULL DEFAULT 0 COMMENT '已兑换次数',
    expire_at     DATETIME     NULL COMMENT '码自身失效时间；NULL = 永久有效',
    status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / DISABLED',
    batch_no      VARCHAR(32)  NULL COMMENT '批次号，便于整批禁用与统计',
    note          VARCHAR(200) NULL COMMENT '备注（用途、渠道、发放对象）',
    created_by    BIGINT       NULL COMMENT '生成人 userId',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_redeem_code (code),
    INDEX idx_redeem_status (status, created_at),
    INDEX idx_redeem_batch (batch_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='兑换码（Phase B 付费验证通道）';

CREATE TABLE IF NOT EXISTS redeem_records (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    code          VARCHAR(32) NOT NULL,
    user_id       BIGINT      NOT NULL,
    plan_code     VARCHAR(32) NOT NULL,
    granted_days  INT         NOT NULL COMMENT '本次赠送天数',
    granted_until DATETIME    NOT NULL COMMENT '兑换后权益到期日（叠加后的结果）',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_redeem_user (code, user_id),
    INDEX idx_redeem_rec_user (user_id, created_at),
    INDEX idx_redeem_rec_time (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='兑换流水（财务对账数据，不随用户注销删除）';
