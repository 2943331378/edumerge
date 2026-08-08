-- ===== EduMerge 自动准备日志表迁移 =====
-- 该表此前只存在于 schema.sql，老库升级时需要单独补齐。

USE edumerge;

CREATE TABLE IF NOT EXISTS auto_prepare_logs (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    doc_id BIGINT NOT NULL COMMENT '文档ID',
    prepare_type VARCHAR(20) NOT NULL COMMENT '生成类型: NOTE/FLASHCARD',
    status VARCHAR(20) DEFAULT 'COMPLETED' COMMENT '状态: COMPLETED/FAILED',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_date (user_id, created_at),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='自动准备日志表';
