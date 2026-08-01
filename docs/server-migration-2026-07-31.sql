-- =====================================================================
-- EduMerge 服务器数据库迁移脚本 (2026-07-31 学习功能升级批次)
-- 用法: 宝塔面板 → 数据库 → edumerge → 管理 → SQL 粘贴执行
--       或 mysql -u root -p edumerge < 本文件
-- 对应迁移源文件: migration_007/008/009/010 (均已幂等, 可安全重复执行)
-- =====================================================================

USE edumerge;

-- ─────────────────────────────────────────────
-- ① 内容核验通道 (migration_007_verify_report.sql)
--    题目存疑上报 + 核验原因持久化
-- ─────────────────────────────────────────────
ALTER TABLE quizzes
  ADD COLUMN verify_reason VARCHAR(500) DEFAULT NULL COMMENT '核验说明: 存疑原因或核实备注',
  ADD COLUMN verified_at DATETIME DEFAULT NULL COMMENT '最近核验时间';

-- ─────────────────────────────────────────────
-- ② 主观题批改 (migration_008_essay_grading.sql)
--    essay_submissions 表 — 简答/论述题批改记录
-- ─────────────────────────────────────────────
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

-- ─────────────────────────────────────────────
-- ③ 学习计划 (migration_009_study_plan.sql)
-- ─────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS study_plans (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) DEFAULT NULL COMMENT '计划标题',
    target_date DATE DEFAULT NULL COMMENT '目标考试日期',
    daily_minutes INT DEFAULT 60 COMMENT '每日计划时长(分钟)',
    days INT DEFAULT 7 COMMENT '计划天数',
    status VARCHAR(16) DEFAULT 'ACTIVE' COMMENT 'ACTIVE|COMPLETED',
    plan_json JSON COMMENT '完整计划JSON备份',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_plan_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习计划';

CREATE TABLE IF NOT EXISTS study_plan_items (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    plan_id BIGINT NOT NULL COMMENT '计划ID',
    day_index INT NOT NULL COMMENT '第几天(1-based)',
    sort_order INT DEFAULT 0 COMMENT '当天排序',
    doc_id BIGINT DEFAULT NULL COMMENT '关联文档ID(可空)',
    concept_name VARCHAR(128) DEFAULT NULL COMMENT '概念/考点名',
    activity_type VARCHAR(32) NOT NULL COMMENT 'READ_NOTE|REVIEW_CARDS|TAKE_QUIZ|WRITE_ESSAY',
    title VARCHAR(200) NOT NULL COMMENT '任务标题',
    estimated_minutes INT DEFAULT 15 COMMENT '预计分钟',
    status VARCHAR(16) DEFAULT 'PENDING' COMMENT 'PENDING|DONE|SKIPPED',
    completed_at DATETIME DEFAULT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_plan_item (plan_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习计划任务';

-- ─────────────────────────────────────────────
-- ④ 全真模考 (migration_010_exam_sessions.sql)
-- ─────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS exam_sessions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) DEFAULT NULL COMMENT '模考标题',
    exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道',
    total_questions INT DEFAULT 0 COMMENT '总题数',
    time_limit_minutes INT DEFAULT 30 COMMENT '限时(分钟)',
    answers_json JSON COMMENT '作答JSON [{quizId, selected, correct}]',
    score_percent DECIMAL(5,2) DEFAULT 0 COMMENT '正确率 0-100',
    report_json JSON COMMENT '考后分析报告JSON',
    status VARCHAR(16) DEFAULT 'IN_PROGRESS' COMMENT 'IN_PROGRESS|SUBMITTED',
    submitted_at DATETIME DEFAULT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_exam_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模拟考试会话';

-- ─────────────────────────────────────────────
-- 校验: 应能看到 4 张新表/字段
-- SELECT TABLE_NAME FROM information_schema.TABLES
--   WHERE TABLE_SCHEMA='edumerge' AND TABLE_NAME IN
--   ('essay_submissions','study_plans','study_plan_items','exam_sessions');
-- SELECT COLUMN_NAME FROM information_schema.COLUMNS
--   WHERE TABLE_SCHEMA='edumerge' AND TABLE_NAME='quizzes'
--   AND COLUMN_NAME IN ('verify_reason','verified_at');
-- =====================================================================
