-- Phase 1 Tutor Mode: 对话历史扩展字段
ALTER TABLE chat_history
  ADD COLUMN mode VARCHAR(20) DEFAULT NULL COMMENT '导师模式: EXPLAIN|SOCRATIC|EXAM',
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL COMMENT '聚焦章节ID',
  ADD COLUMN parts_json JSON DEFAULT NULL COMMENT '结构化 parts (Agent 工具结果、确认卡片等)';
