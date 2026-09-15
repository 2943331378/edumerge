-- ═══════════════════════════════════════════════════════════
-- migration_024_subject_mindmap_note.sql
-- 学科级思维导图 / 学习笔记：doc_id 放开为可空，新增 subject_id
-- 幂等：可重复执行（MODIFY/ADD COLUMN 在 MySQL 8 需先判断，见下方说明）
-- ═══════════════════════════════════════════════════════════

-- mind_maps.doc_id 允许 NULL（学科级导图无单一文档）
ALTER TABLE mind_maps MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）';
ALTER TABLE mind_maps ADD COLUMN subject_id BIGINT NULL COMMENT '学科空间ID（学科级导图）' AFTER doc_id;
ALTER TABLE mind_maps ADD INDEX idx_subject_id (subject_id);

-- study_notes.doc_id 允许 NULL
ALTER TABLE study_notes MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）';
ALTER TABLE study_notes ADD COLUMN subject_id BIGINT NULL COMMENT '学科空间ID（学科级笔记）' AFTER doc_id;
ALTER TABLE study_notes ADD INDEX idx_subject_id (subject_id);
