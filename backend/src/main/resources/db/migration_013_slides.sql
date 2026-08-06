-- ===== EduMerge 演示文稿(Slides) 数据库迁移 =====
-- slides + slide_pages 两张表
-- 遵循现有约定: snake_case / 无前缀 / 逻辑删除 / 无外键(应用层级联)

USE edumerge;

CREATE TABLE IF NOT EXISTS slides (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    doc_id BIGINT NOT NULL COMMENT '所属文档ID',
    user_id BIGINT NOT NULL COMMENT '所属用户ID',
    section_id BIGINT DEFAULT NULL COMMENT '大纲章节ID(可选)',
    title VARCHAR(255) NOT NULL COMMENT '演示文稿标题',
    deck_id BIGINT DEFAULT NULL COMMENT '关联卡片组ID(走统一资产列表时使用)',
    status VARCHAR(16) NOT NULL DEFAULT 'GENERATING' COMMENT 'GENERATING|COMPLETE|PARTIAL|FAILED',
    total_pages INT NOT NULL DEFAULT 0 COMMENT '总页数',
    study_mode VARCHAR(16) DEFAULT NULL COMMENT '学习模式 UNDERSTAND|EXAM',
    exam_track VARCHAR(16) DEFAULT NULL COMMENT '考试方向(考公/考研等)',
    quota_cost INT NOT NULL DEFAULT 0 COMMENT '消耗配额次数(页数)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_slide_doc (doc_id, deleted),
    INDEX idx_slide_user (user_id, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='演示文稿主表';

CREATE TABLE IF NOT EXISTS slide_pages (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    slide_id BIGINT NOT NULL COMMENT '所属文稿ID',
    page_index INT NOT NULL COMMENT '页码(1-based)',
    page_title VARCHAR(255) DEFAULT NULL COMMENT '页标题',
    html_content MEDIUMTEXT NOT NULL COMMENT '单页HTML(已sanitize后落库)',
    anim_markers JSON DEFAULT NULL COMMENT '页内动画标记列表(data-anim 与 .anim 统计)',
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETE' COMMENT 'COMPLETE|FAILED',
    error_msg VARCHAR(512) DEFAULT NULL COMMENT '失败原因(FAILED时)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_page_slide (slide_id, page_index, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='演示文稿页表';
