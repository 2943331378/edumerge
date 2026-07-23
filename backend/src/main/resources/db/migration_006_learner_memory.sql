-- Phase 3 Tutor Mode: learner_memory 长期记忆表
CREATE TABLE IF NOT EXISTS learner_memory (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  doc_id BIGINT NULL COMMENT '关联文档（全局记忆为 NULL）',
  kind VARCHAR(30) NOT NULL COMMENT '记忆类型: PREF=偏好 WEAK=薄弱点 FACT=学习事实 GOAL=目标',
  content VARCHAR(500) NOT NULL COMMENT '记忆内容',
  evidence VARCHAR(500) NULL COMMENT '证据来源',
  deleted TINYINT DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  INDEX idx_lm_user (user_id),
  INDEX idx_lm_user_doc (user_id, doc_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习者长期记忆';
