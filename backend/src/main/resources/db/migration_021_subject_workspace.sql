-- ===== EduMerge 迁移 021：学科空间（Subject Workspace） =====
-- 组织单元从「单文档」升级为「学科」：一个学科挂载多份文档，
-- 卡组（card_decks）可挂到学科维度，支持跨文档出题与统计聚合。
-- 说明：学科-文档是「引用」关系（多对多），不复制文档本体。

USE edumerge;

-- ===== 学科空间表 =====
CREATE TABLE IF NOT EXISTS subjects (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '学科ID',
    user_id BIGINT NOT NULL COMMENT '归属用户ID',
    name VARCHAR(64) NOT NULL COMMENT '学科名称，如「408 计算机学科基础」',
    description VARCHAR(512) COMMENT '学科描述',
    color VARCHAR(16) COMMENT '空间标识色（前端展示用）',
    target_exam_date DATE COMMENT '目标考试日期（学习计划倒排用，P2）',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / ARCHIVED',
    is_default TINYINT NOT NULL DEFAULT 0 COMMENT '是否默认空间（兼容存量单文档模式）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_user (user_id, deleted),
    INDEX idx_user_default (user_id, is_default, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学科空间表';

-- ===== 学科-文档关联表（多对多，引用而非复制） =====
CREATE TABLE IF NOT EXISTS subject_documents (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
    subject_id BIGINT NOT NULL COMMENT '学科ID',
    document_id BIGINT NOT NULL COMMENT '文档ID',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '学习路径排序，越小越靠前',
    added_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
    UNIQUE KEY uk_subject_doc (subject_id, document_id),
    INDEX idx_document (document_id),
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE CASCADE,
    FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学科-文档关联表';

-- ===== 卡组支持学科维度 =====
-- doc_id 放宽为可空：学科级卡组 doc_id=NULL、subject_id 有值；单文档卡组保持现状。
ALTER TABLE card_decks MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级卡组为NULL）';
ALTER TABLE card_decks ADD COLUMN subject_id BIGINT NULL COMMENT '关联学科ID（单文档卡组为NULL）' AFTER doc_id;
ALTER TABLE card_decks ADD INDEX idx_subject_id (subject_id);

-- ===== 答题记录支持学科维度 =====
-- 学科级卡组的答题记录 doc_id=NULL、subject_id 有值；题目本身仍保留各自真实 doc_id。
ALTER TABLE quiz_attempts MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级答题为NULL）';
ALTER TABLE quiz_attempts ADD COLUMN subject_id BIGINT NULL COMMENT '关联学科ID（单文档答题为NULL）' AFTER doc_id;
ALTER TABLE quiz_attempts ADD INDEX idx_subject_id (subject_id);

-- ===== 存量数据迁移：为每个有文档的用户创建「默认空间」并挂载存量文档（幂等） =====
INSERT INTO subjects (user_id, name, is_default, created_at, updated_at)
SELECT d.user_id, '默认空间', 1, NOW(), NOW()
FROM (SELECT DISTINCT user_id FROM documents WHERE deleted = 0) d
WHERE NOT EXISTS (
    SELECT 1 FROM subjects s WHERE s.user_id = d.user_id AND s.is_default = 1 AND s.deleted = 0
);

INSERT INTO subject_documents (subject_id, document_id, sort_order, added_at)
SELECT s.id, d.id, 0, NOW()
FROM documents d
JOIN subjects s ON s.user_id = d.user_id AND s.is_default = 1 AND s.deleted = 0
WHERE d.deleted = 0
AND NOT EXISTS (
    SELECT 1 FROM subject_documents sd WHERE sd.subject_id = s.id AND sd.document_id = d.id
);
