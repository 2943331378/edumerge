-- ===== EduMerge 内容核验通道 数据库迁移 =====
-- 题目存疑上报 + 核验原因持久化
-- MySQL 5.7+ 兼容语法

USE edumerge;

-- quizzes 扩展: 核验原因(存疑/已核实时记录说明)
ALTER TABLE quizzes
  ADD COLUMN verify_reason VARCHAR(500) DEFAULT NULL COMMENT '核验说明: 存疑原因或核实备注',
  ADD COLUMN verified_at DATETIME DEFAULT NULL COMMENT '最近核验时间';
