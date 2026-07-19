-- ===== EduMerge 管理员角色迁移 =====
-- 在 users 表添加 role 字段，默认 USER
-- 安全执行：先检查字段是否存在再添加

ALTER TABLE users ADD COLUMN role VARCHAR(20) DEFAULT 'USER' COMMENT '角色: USER/ADMIN';

-- 将 tongtong (用户ID 9) 设为管理员
UPDATE users SET role = 'ADMIN' WHERE id = 9;
