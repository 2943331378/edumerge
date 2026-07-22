-- ===== EduMerge 应试模式 Phase 1 数据库迁移 =====
-- 新增 study_mode / exam_track + section_coverage 表 + quiz/flashcard 扩展字段

USE edumerge;

-- documents 表扩展: 双模式 + 考试赛道
ALTER TABLE documents
  ADD COLUMN IF NOT EXISTS study_mode VARCHAR(20) DEFAULT 'UNDERSTAND'
    COMMENT '学习模式: UNDERSTAND|EXAM',
  ADD COLUMN IF NOT EXISTS exam_track VARCHAR(40) DEFAULT NULL
    COMMENT '考试赛道: KAOYAN_ZHUANYE|KAOGONG_GONGJI|CUSTOM|...',
  ADD COLUMN IF NOT EXISTS exam_date DATE DEFAULT NULL
    COMMENT '目标考试日期',
  ADD COLUMN IF NOT EXISTS suggested_exam_track VARCHAR(40) DEFAULT NULL
    COMMENT '分类器建议的考试赛道',
  ADD COLUMN IF NOT EXISTS suggested_study_mode VARCHAR(20) DEFAULT NULL
    COMMENT '分类器建议的学习模式';

-- 章节覆盖进度表
CREATE TABLE IF NOT EXISTS section_coverage (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    section_id VARCHAR(64) NOT NULL COMMENT '大纲节点id, 如s1-2',
    section_title VARCHAR(200) COMMENT '章节标题',
    level INT DEFAULT 1 COMMENT '大纲层级',
    weight VARCHAR(20) DEFAULT 'normal' COMMENT '权重: high/normal',
    start_chunk INT DEFAULT 0 COMMENT '起始chunk索引',
    end_chunk INT DEFAULT 0 COMMENT '结束chunk索引',
    key_concepts_json JSON COMMENT '考点清单JSON',
    quiz_target INT DEFAULT 15 COMMENT '目标题目数',
    card_target INT DEFAULT 20 COMMENT '目标卡片数',
    quiz_count INT DEFAULT 0 COMMENT '已生成题目数',
    card_count INT DEFAULT 0 COMMENT '已生成卡片数',
    covered_concepts_json JSON COMMENT '已覆盖考点JSON',
    status VARCHAR(20) DEFAULT 'PENDING'
      COMMENT 'PENDING|GENERATING|PARTIAL|READY|FAILED',
    mastery INT DEFAULT 0 COMMENT '掌握度 0-100',
    last_generated_at DATETIME COMMENT '最近生成时间',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_doc_section (doc_id, section_id),
    INDEX idx_sc_user (user_id),
    INDEX idx_sc_status (status),
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='章节覆盖进度';

-- flashcards 扩展: 章节关联 + 应试字段
ALTER TABLE flashcards
  ADD COLUMN IF NOT EXISTS section_id VARCHAR(64) DEFAULT NULL
    COMMENT '大纲节点id',
  ADD COLUMN IF NOT EXISTS exam_point VARCHAR(200) DEFAULT NULL
    COMMENT '考点名称',
  ADD COLUMN IF NOT EXISTS card_type VARCHAR(30) DEFAULT NULL
    COMMENT '卡片类型: DEFINITION|COMPARISON|CLOZE|MNEMONIC|PITFALL|APPLICATION',
  ADD COLUMN IF NOT EXISTS source_chunk_index INT DEFAULT NULL
    COMMENT '溯源chunk索引（替代按下标错绑）';

-- quizzes 扩展: 章节关联 + 应试字段 + 校验状态
ALTER TABLE quizzes
  ADD COLUMN IF NOT EXISTS section_id VARCHAR(64) DEFAULT NULL
    COMMENT '大纲节点id',
  ADD COLUMN IF NOT EXISTS exam_point VARCHAR(200) DEFAULT NULL
    COMMENT '考点名称',
  ADD COLUMN IF NOT EXISTS cognitive_level VARCHAR(20) DEFAULT NULL
    COMMENT '认知层级: remember|understand|apply|analyze',
  ADD COLUMN IF NOT EXISTS source_chunk_index INT DEFAULT NULL
    COMMENT '溯源chunk索引',
  ADD COLUMN IF NOT EXISTS verify_status VARCHAR(20) DEFAULT 'UNVERIFIED'
    COMMENT '校验状态: UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW';

-- card_decks 扩展: 章节关联 + 学习模式
ALTER TABLE card_decks
  ADD COLUMN IF NOT EXISTS section_id VARCHAR(64) DEFAULT NULL
    COMMENT '大纲节点id',
  ADD COLUMN IF NOT EXISTS study_mode VARCHAR(20) DEFAULT NULL
    COMMENT '学习模式: UNDERSTAND|EXAM';
