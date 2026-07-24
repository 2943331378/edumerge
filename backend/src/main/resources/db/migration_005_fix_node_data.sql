-- ===== EduMerge hotfix: mind_maps 补 node_data 列 =====
-- 执行: mysql -u root -p edumerge < migration_005_fix_node_data.sql

USE edumerge;

-- MySQL does not support IF NOT EXISTS for ALTER TABLE ADD COLUMN.
-- If the column already exists, this is a safe no-op (the error can be ignored).
ALTER TABLE mind_maps
  ADD COLUMN node_data JSON DEFAULT NULL COMMENT '增强节点数据 [{heading, technique, code, mistake, examRef}]' AFTER content;
