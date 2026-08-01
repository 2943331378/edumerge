-- ===== EduMerge 主观题批改 数据库迁移 =====
-- essay_submissions 表 — 简答/论述题批改记录
-- MySQL 5.7+ 兼容语法

USE edumerge;

CREATE TABLE IF NOT EXISTS essay_submissions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    question TEXT COMMENT '题目内容',
    answer TEXT COMMENT '学生作答',
    score INT DEFAULT NULL COMMENT '批改评分 0-100',
    feedback_json JSON COMMENT '批改结果JSON',
    source_segment VARCHAR(1000) COMMENT '题目溯源片段',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_essay_doc (doc_id),
    INDEX idx_essay_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主观题批改记录';
