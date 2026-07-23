-- ===== EduMerge hotfix: mind_maps 补 node_data 列 =====
-- 执行: mysql -u root -p edumerge < migration_005_fix_node_data.sql

USE edumerge;

ALTER TABLE mind_maps
  ADD COLUMN IF NOT EXISTS node_data JSON DEFAULT NULL COMMENT '增强节点数据 [{heading, technique, code, mistake, examRef}]' AFTER content;
