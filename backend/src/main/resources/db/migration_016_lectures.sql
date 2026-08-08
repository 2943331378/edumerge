-- ===== EduMerge 讲解文稿(Lectures) 数据库迁移 =====
-- 新架构：LLM 生成结构化讲解场景，前端固定模板渲染。
-- 旧 slides / slide_pages 保留，不回滚删除。

USE edumerge;

CREATE TABLE IF NOT EXISTS lectures (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '讲解文稿ID',
    user_id BIGINT NOT NULL COMMENT '所属用户ID',
    doc_id BIGINT NOT NULL COMMENT '所属文档ID',
    title VARCHAR(255) NOT NULL COMMENT '文稿标题',
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFTED' COMMENT 'DRAFTED|GENERATING|COMPLETE|PARTIAL|FAILED',
    target_minutes INT DEFAULT 10 COMMENT '目标时长(分钟)',
    tone VARCHAR(20) DEFAULT 'UNDERSTAND' COMMENT '讲解风格 UNDERSTAND|EXAM|HEURISTIC',
    section_context TEXT NULL COMMENT '章节上下文',
    start_chunk INT NULL COMMENT '起始chunk',
    end_chunk INT NULL COMMENT '结束chunk',
    total_scenes INT NOT NULL DEFAULT 0 COMMENT '讲解场景数',
    outline_json LONGTEXT NULL COMMENT '用户确认后的讲解路线JSON',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_lecture_doc (doc_id, deleted),
    INDEX idx_lecture_user (user_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='讲解文稿主表';

CREATE TABLE IF NOT EXISTS lecture_scenes (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '场景ID',
    lecture_id BIGINT NOT NULL COMMENT '所属文稿ID',
    scene_no INT NOT NULL COMMENT '场景序号(1-based)',
    title VARCHAR(255) NOT NULL COMMENT '场景标题',
    role VARCHAR(30) DEFAULT 'concept' COMMENT '教学角色 hook|concept|mechanism|example|pitfall|recap',
    template VARCHAR(30) DEFAULT 'concept' COMMENT '视觉模板 hook|concept|flow|compare|example|pitfall|recap',
    duration_sec INT NOT NULL DEFAULT 45 COMMENT '预计讲解秒数',
    visual_json LONGTEXT NULL COMMENT '视觉内容JSON',
    narration_json LONGTEXT NULL COMMENT '分段讲解JSON',
    source_refs_json JSON NULL COMMENT '原文引用JSON',
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETE' COMMENT 'COMPLETE|FAILED',
    error_msg VARCHAR(512) DEFAULT NULL COMMENT '失败原因',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_lecture_scene (lecture_id, scene_no, deleted),
    INDEX idx_scene_lecture (lecture_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='讲解文稿场景表';
