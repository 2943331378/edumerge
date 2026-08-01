USE edumerge;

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
