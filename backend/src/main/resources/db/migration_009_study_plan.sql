-- ===== EduMerge 学习计划(Planner) 数据库迁移 =====
-- study_plans + study_plan_items 两张表
-- MySQL 5.7+ 兼容语法, 无外键, 应用层级联删除

USE edumerge;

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
