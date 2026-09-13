-- ===== EduMerge 迁移 022：资料广场（官方资料 + 用户共建） =====
-- documents 增加来源/可见性/分类/年份标签，支撑「资料广场 + 共建审核 + AI 生成文档」。
-- 存量数据无需迁移：默认 UPLOAD/PRIVATE，广场仅展示 visibility=PUBLIC 的文档。

USE edumerge;

ALTER TABLE documents
    ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT 'UPLOAD' COMMENT '来源: UPLOAD=用户上传 / OFFICIAL=官方资料 / AI_GENERATED=AI 生成' AFTER suggested_study_mode,
    ADD COLUMN visibility VARCHAR(16) NOT NULL DEFAULT 'PRIVATE' COMMENT '可见性: PRIVATE / PUBLIC_PENDING=待审核 / PUBLIC=已上架 / REJECTED=审核拒绝' AFTER source_type,
    ADD COLUMN year_label VARCHAR(16) NULL COMMENT '年份标签（如「2026」，考纲类资料版本化用）' AFTER visibility,
    ADD COLUMN category VARCHAR(64) NULL COMMENT '广场分类（如 408 / 数学二 / 公共课）' AFTER year_label;

ALTER TABLE documents ADD INDEX idx_visibility (visibility, status);
ALTER TABLE documents ADD INDEX idx_category (category);
