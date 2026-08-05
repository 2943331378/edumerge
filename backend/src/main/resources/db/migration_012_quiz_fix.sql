USE edumerge;

-- ===== 答题模块修复：2026-08-05 =====
-- 1. 模考会话增加组卷题目快照：交卷时校验作答集合，防止只交会做的题刷分
ALTER TABLE exam_sessions
    ADD COLUMN quiz_ids_json JSON NULL COMMENT '组卷题目ID快照 [quizId,...]' AFTER time_limit_minutes;

-- 2. 测验答题记录增加类型：QUIZ=正式测验 / REVIEW=错题回顾，统计与历史按类型区分
ALTER TABLE quiz_attempts
    ADD COLUMN attempt_type VARCHAR(16) NOT NULL DEFAULT 'QUIZ' COMMENT 'QUIZ|REVIEW' AFTER deck_id;
