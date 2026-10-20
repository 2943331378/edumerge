-- ===== EduMerge 数据库初始化脚本 =====
-- 合并所有增量变更，新设备首次执行即可获得完整表结构
-- Spring Boot 通过 sql.init.continue-on-error=true 保证重复执行安全
--
-- ===== 设计约定（勿破坏）=====
-- 1. 级联删除：业务主体表（users/documents）被删时，派生数据由外键 ON DELETE CASCADE 清理，
--    消除孤儿行；此前 021~024 系新表因"应用层级联"未加 FK，现已统一补齐（见文件尾部增量段）。
-- 2. 逻辑删除：仅"需要回收站/恢复语义"的表加 deleted 列（全局 logic-delete-field: deleted）；
--    关联表/流水表（subject_documents、flashcard_review_logs、user_mastered_quizzes、
--    document_chunks 等）为物理删除，不加 deleted 属有意设计，勿当缺陷修复。
-- 3. JSON 列（options/answers_json/plan_json 等）结构由代码契约维护，变更须同步核对
--    迁移脚本与读取方（历史上 migration_011/012 修复过 answer_details 格式，引以为戒）。
-- 4. milvus 向量与 MySQL document_chunks 按 (document_id, chunk_index) 对齐，
--    Milvus 主键为 autoID，无需回写 milvus_id（该死列已于 migration_025 清理）。

-- ===== 创建数据库 =====
CREATE DATABASE IF NOT EXISTS edumerge CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE edumerge;

-- ===== 用户表 =====
CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '用户ID',
    username VARCHAR(50) NOT NULL UNIQUE COMMENT '用户名',
    email VARCHAR(100) NOT NULL UNIQUE COMMENT '邮箱',
    password VARCHAR(255) NOT NULL COMMENT '密码（加密后）',
    display_name VARCHAR(100) COMMENT '显示名称',
    status INT DEFAULT 1 COMMENT '用户状态：0=禁用，1=启用',
    role VARCHAR(20) DEFAULT 'USER' COMMENT '角色: USER/ADMIN (migration_002)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除：0=未删除，1=已删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_username (username),
    INDEX idx_email (email),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- ===== 文档表 =====
CREATE TABLE IF NOT EXISTS documents (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '文档ID',
    document_id VARCHAR(64) COMMENT 'Milvus 文档UUID (向量检索标识)',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) NOT NULL COMMENT '文档标题',
    description TEXT COMMENT '文档描述',
    file_name VARCHAR(255) NOT NULL COMMENT '原始文件名',
    file_size BIGINT COMMENT '文件大小（字节）',
    file_type VARCHAR(20) COMMENT '文件类型：pdf, doc, docx, ppt, pptx, txt, md, html, xlsx, csv',
    file_path VARCHAR(500) COMMENT '文件存储路径',
    status VARCHAR(20) DEFAULT 'UPLOADING' COMMENT '文档状态：UPLOADING, PROCESSING, COMPLETED, FAILED',
    status_message VARCHAR(500) COMMENT '状态信息',
    chunk_count INT COMMENT '分块数量',
    vector_count INT COMMENT '向量数量',
    page_count INT COMMENT '文档页数/幻灯片数/工作表数',
    subject_type VARCHAR(20) DEFAULT 'GENERAL' COMMENT '学科类型: ALGORITHM/MATH/PROGRAMMING/SCIENCE/THEORY/MEDICAL/HUMANITIES/GENERAL',
    study_mode VARCHAR(20) DEFAULT 'UNDERSTAND' COMMENT '学习模式: UNDERSTAND|EXAM (migration_003)',
    exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道: KAOYAN_ZHUANYE|KAOGONG_GONGJI|CUSTOM|... (migration_003)',
    exam_date DATE DEFAULT NULL COMMENT '目标考试日期 (migration_003)',
    suggested_exam_track VARCHAR(40) DEFAULT NULL COMMENT '分类器建议的考试赛道 (migration_003)',
    suggested_study_mode VARCHAR(20) DEFAULT NULL COMMENT '分类器建议的学习模式 (migration_003)',
    archived TINYINT DEFAULT 0 COMMENT '归档标记: 0=活跃, 1=已归档',
    source_type VARCHAR(16) NOT NULL DEFAULT 'UPLOAD' COMMENT '来源: UPLOAD=用户上传 / OFFICIAL=官方资料 / AI_GENERATED=AI 生成',
    visibility VARCHAR(16) NOT NULL DEFAULT 'PRIVATE' COMMENT '可见性: PRIVATE / PUBLIC_PENDING=待审核 / PUBLIC=已上架 / REJECTED=审核拒绝',
    year_label VARCHAR(16) COMMENT '年份标签（如「2026」，考纲类资料版本化用）',
    category VARCHAR(64) COMMENT '广场分类（如 408 / 数学二 / 公共课）',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_document_id (document_id),
    INDEX idx_status (status),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档表';

-- ===== 站内通知表 =====
CREATE TABLE IF NOT EXISTS notifications (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
    user_id BIGINT NOT NULL COMMENT '接收用户ID',
    type VARCHAR(32) NOT NULL COMMENT 'HUB_APPROVED / HUB_REJECTED / SYSTEM',
    title VARCHAR(200) NOT NULL COMMENT '通知标题',
    content VARCHAR(500) COMMENT '通知内容',
    link VARCHAR(200) COMMENT '前端跳转路径',
    is_read TINYINT NOT NULL DEFAULT 0 COMMENT '是否已读',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_notification_user_read (user_id, is_read),
    INDEX idx_notification_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站内通知';

-- ===== 学科空间表 =====
CREATE TABLE IF NOT EXISTS subjects (    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '学科ID',
    user_id BIGINT NOT NULL COMMENT '归属用户ID',
    name VARCHAR(64) NOT NULL COMMENT '学科名称，如「408 计算机学科基础」',
    description VARCHAR(512) COMMENT '学科描述',
    color VARCHAR(16) COMMENT '空间标识色（前端展示用）',
    target_exam_date DATE COMMENT '目标考试日期（学习计划倒排用）',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / ARCHIVED',
    is_default TINYINT NOT NULL DEFAULT 0 COMMENT '是否默认空间（兼容存量单文档模式）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_user (user_id, deleted),
    INDEX idx_user_default (user_id, is_default, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学科空间表';

-- ===== 学科-文档关联表（多对多，引用而非复制） =====
CREATE TABLE IF NOT EXISTS subject_documents (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
    subject_id BIGINT NOT NULL COMMENT '学科ID',
    document_id BIGINT NOT NULL COMMENT '文档ID',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '学习路径排序，越小越靠前',
    added_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
    UNIQUE KEY uk_subject_doc (subject_id, document_id),
    INDEX idx_document (document_id),
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE CASCADE,
    FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学科-文档关联表';

-- ===== 文档分块表 =====
CREATE TABLE IF NOT EXISTS document_chunks (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '分块ID',
    document_id BIGINT NOT NULL COMMENT '文档ID',
    chunk_index INT NOT NULL COMMENT '分块索引',
    content LONGTEXT NOT NULL COMMENT '分块内容',
    token_count INT COMMENT '令牌数量',
    embedding_status VARCHAR(20) DEFAULT 'PENDING' COMMENT '向量化状态：PENDING, PROCESSING, COMPLETED, FAILED',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_document_id (document_id),
    INDEX idx_embedding_status (embedding_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档分块表';

-- ===== 会话表 =====
CREATE TABLE IF NOT EXISTS sessions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '会话ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    title VARCHAR(200) COMMENT '会话标题',
    status VARCHAR(20) DEFAULT 'ACTIVE' COMMENT '状态: ACTIVE, ARCHIVED',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_doc_id (doc_id),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会话表';

-- ===== 对话历史表 =====
CREATE TABLE IF NOT EXISTS chat_history (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '对话ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    session_id VARCHAR(100) COMMENT '会话ID',
    query TEXT NOT NULL COMMENT '用户问题',
    response LONGTEXT COMMENT '模型回答',
    retrieved_documents INT COMMENT '检索到的文档数量',
    confidence DECIMAL(5, 4) COMMENT '置信度',
    tokens_used INT COMMENT '使用的令牌数',
    is_helpful INT COMMENT '用户反馈：1=有用，0=无用，null=未反馈',
    feedback_reason VARCHAR(500) COMMENT '反馈原因 (用户自定义)',
    activity_type VARCHAR(20) DEFAULT NULL COMMENT '活动上下文: notes/mindmap/flashcards/quiz/flownote',
    mode VARCHAR(20) DEFAULT NULL COMMENT '导师模式: EXPLAIN|SOCRATIC|EXAM (migration_004)',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '聚焦章节ID (migration_004)',
    parts_json JSON DEFAULT NULL COMMENT '结构化 parts (Agent 工具结果、确认卡片等) (migration_004)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_session_id (session_id),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话历史表';

-- ===== 系统日志表 =====
CREATE TABLE IF NOT EXISTS system_logs (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '日志ID',
    user_id BIGINT COMMENT '用户ID',
    action VARCHAR(100) COMMENT '操作类型',
    resource_type VARCHAR(50) COMMENT '资源类型',
    resource_id BIGINT COMMENT '资源ID',
    request_data LONGTEXT COMMENT '请求数据',
    response_data LONGTEXT COMMENT '响应数据',
    status INT COMMENT '状态码',
    error_message VARCHAR(500) COMMENT '错误信息',
    ip_address VARCHAR(50) COMMENT 'IP地址',
    user_agent VARCHAR(500) COMMENT '用户代理',
    duration_ms BIGINT COMMENT '执行耗时（毫秒）',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_user_id (user_id),
    INDEX idx_action (action),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统日志表';

-- ===== 对话会话表 =====
CREATE TABLE IF NOT EXISTS conversations (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '会话ID',
    session_id VARCHAR(64) NOT NULL UNIQUE COMMENT '前端对话UUID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT COMMENT '关联文档ID',
    doc_uuid VARCHAR(128) COMMENT 'Milvus 文档UUID (向量检索标识)',
    title VARCHAR(200) DEFAULT '新对话' COMMENT '对话标题',
    exchange_count INT DEFAULT 0 COMMENT '累计对话轮数 (FlowNote 自动提取触发依据)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_session_id (session_id),
    INDEX idx_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话会话表';

-- ===== 卡片组表 =====
CREATE TABLE IF NOT EXISTS card_decks (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '卡片组ID',
    doc_id BIGINT NULL COMMENT '关联文档ID（学科级卡组为NULL）',
    subject_id BIGINT NULL COMMENT '关联学科ID（单文档卡组为NULL）',
    title VARCHAR(200) NOT NULL COMMENT '组标题',
    type VARCHAR(20) NOT NULL COMMENT 'FLASHCARD / QUIZ / MIND_MAP / NOTE',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id (migration_003)',
    study_mode VARCHAR(20) DEFAULT NULL COMMENT '学习模式: UNDERSTAND|EXAM (migration_003)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_doc_id (doc_id),
    INDEX idx_subject_id (subject_id),
    INDEX idx_type (type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='卡片组表';

-- ===== 思维导图表 =====
CREATE TABLE IF NOT EXISTS mind_maps (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '思维导图ID',
    doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）(migration_024)',
    subject_id BIGINT NULL COMMENT '学科空间ID（学科级导图）(migration_024)',
    deck_id BIGINT NOT NULL COMMENT '关联卡片组ID',
    content TEXT NOT NULL COMMENT 'Markdown格式的树状思维导图',
    node_data JSON DEFAULT NULL COMMENT '增强节点数据 [{heading, technique, code, mistake, examRef}]',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (deck_id) REFERENCES card_decks(id) ON DELETE CASCADE,
    INDEX idx_doc_id (doc_id),
    INDEX idx_subject_id (subject_id),
    INDEX idx_deck_id (deck_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='思维导图表';

-- ===== 学习笔记表 =====
CREATE TABLE IF NOT EXISTS study_notes (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '学习笔记ID',
    doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）(migration_024)',
    subject_id BIGINT NULL COMMENT '学科空间ID（学科级笔记）(migration_024)',
    deck_id BIGINT NOT NULL COMMENT '关联卡片组ID',
    title VARCHAR(200) NOT NULL COMMENT '笔记标题',
    content LONGTEXT NOT NULL COMMENT 'Markdown格式的学习笔记',
    source_summary LONGTEXT COMMENT '参考片段摘要',
    requirements VARCHAR(500) COMMENT '用户自定义生成要求',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (deck_id) REFERENCES card_decks(id) ON DELETE CASCADE,
    INDEX idx_doc_id (doc_id),
    INDEX idx_subject_id (subject_id),
    INDEX idx_deck_id (deck_id),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学习笔记表';

-- ===== 学习卡片表 =====
CREATE TABLE IF NOT EXISTS flashcards (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '卡片ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    deck_id BIGINT COMMENT '关联卡片组ID',
    user_id BIGINT COMMENT '创建用户ID',
    question TEXT NOT NULL COMMENT '问题',
    answer TEXT NOT NULL COMMENT '答案',
    explanation TEXT COMMENT '解析/知识扩展',
    source_segment TEXT COMMENT '内容源自文档的片段引用 (实现数据可追溯)',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id (migration_003)',
    exam_point VARCHAR(200) DEFAULT NULL COMMENT '考点名称 (migration_003)',
    card_type VARCHAR(30) DEFAULT NULL COMMENT '卡片类型: DEFINITION|COMPARISON|CLOZE|MNEMONIC|PITFALL|APPLICATION (migration_003)',
    source_chunk_index INT DEFAULT NULL COMMENT '溯源chunk索引 (migration_003)',
    status VARCHAR(20) DEFAULT 'ACTIVE' COMMENT '状态: ACTIVE, ARCHIVED',
    difficulty INT DEFAULT 0 COMMENT '难度等级: 0=未评估, 1-5',
    review_count INT DEFAULT 0 COMMENT '复习次数',
    last_reviewed_at DATETIME COMMENT '最近复习时间',
    ease_factor DOUBLE DEFAULT 2.5 COMMENT 'SM-2 简易因子 (最低1.3, 默认2.5)',
    review_interval INT DEFAULT 0 COMMENT '当前复习间隔(天), 0=新卡片未复习',
    next_review_at DATETIME DEFAULT NULL COMMENT '下次复习时间 (NULL=新卡片或已归档)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL,
    INDEX idx_doc_id (doc_id),
    INDEX idx_user_id (user_id),
    INDEX idx_status (status),
    INDEX idx_deck_id (deck_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学习卡片表';

-- ===== 测试题表 =====
CREATE TABLE IF NOT EXISTS quizzes (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '测试题ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    deck_id BIGINT COMMENT '关联卡片组ID',
    user_id BIGINT COMMENT '创建用户ID',
    question TEXT NOT NULL COMMENT '问题',
    options JSON COMMENT '选项列表 (JSON格式, 如: ["A.选项1","B.选项2","C.选项3","D.选项4"])',
    answer VARCHAR(500) NOT NULL COMMENT '正确答案',
    explanation TEXT COMMENT '解析/知识扩展',
    source_segment TEXT COMMENT '题目源自文档的片段引用 (实现数据可追溯)',
    section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id (migration_003)',
    exam_point VARCHAR(200) DEFAULT NULL COMMENT '考点名称 (migration_003)',
    cognitive_level VARCHAR(20) DEFAULT NULL COMMENT '认知层级: remember|understand|apply|analyze (migration_003)',
    source_chunk_index INT DEFAULT NULL COMMENT '溯源chunk索引 (migration_003)',
    verify_status VARCHAR(20) DEFAULT 'UNVERIFIED' COMMENT '校验状态: UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW (migration_003)',
    verify_reason VARCHAR(500) DEFAULT NULL COMMENT '核验说明: 存疑原因或核实备注 (migration_007)',
    verified_at DATETIME DEFAULT NULL COMMENT '最近核验时间 (migration_007)',
    quiz_type VARCHAR(20) DEFAULT 'SINGLE' COMMENT '题型: SINGLE=单选, FILL_BLANK=填空',
    difficulty INT DEFAULT 0 COMMENT '难度等级: 0=未评估, 1-5',
    status VARCHAR(20) DEFAULT 'ACTIVE' COMMENT '状态: ACTIVE, ARCHIVED',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL,
    INDEX idx_doc_id (doc_id),
    INDEX idx_user_id (user_id),
    INDEX idx_quiz_type (quiz_type),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='测试题表';

-- ===== 测验答题记录表 =====
CREATE TABLE IF NOT EXISTS quiz_attempts (
    attempt_type VARCHAR(16) NOT NULL DEFAULT 'QUIZ' COMMENT 'QUIZ|REVIEW',
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT NULL COMMENT '关联文档ID（学科级答题为NULL）',
    subject_id BIGINT NULL COMMENT '关联学科ID（单文档答题为NULL）',
    deck_id BIGINT NOT NULL COMMENT '关联卡片组ID',
    total_questions INT NOT NULL COMMENT '总题数',
    correct_count INT NOT NULL COMMENT '正确数',
    score_percent DOUBLE COMMENT '正确率 (%)',
    answer_details JSON COMMENT '答题详情 [{quizId, selectedAnswer, correct}]',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_doc_id (doc_id),
    INDEX idx_subject_id (subject_id),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='测验答题记录表';

-- ===== FlowNote 持续学习日志表 =====
CREATE TABLE IF NOT EXISTS flow_notes (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '条目ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    session_id VARCHAR(64) COMMENT '关联对话会话ID',
    category VARCHAR(20) NOT NULL COMMENT '分类: KEY_POINT | QUESTION | EXAMPLE | REVIEW',
    title VARCHAR(300) NOT NULL COMMENT '条目标题',
    content LONGTEXT NOT NULL COMMENT 'Markdown 正文',
    source_segment LONGTEXT COMMENT '源文档片段引用',
    source_type VARCHAR(20) NOT NULL DEFAULT 'AI_GENERATED' COMMENT '来源: AI_GENERATED | USER_WRITTEN | CHAT_EXTRACTED',
    chat_history_id BIGINT COMMENT '关联原始对话记录ID',
    is_reviewed TINYINT DEFAULT 0 COMMENT '是否已复习: 0=未复习 1=已复习',
    reviewed_at DATETIME COMMENT '最近复习时间',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_user_id (user_id),
    INDEX idx_doc_id (doc_id),
    INDEX idx_session_id (session_id),
    INDEX idx_category (category),
    INDEX idx_is_reviewed (is_reviewed),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='FlowNote 学习日志表';

-- ===== 闪卡复习记录表 (SM-2) =====
CREATE TABLE IF NOT EXISTS flashcard_review_logs (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    flashcard_id BIGINT NOT NULL COMMENT '卡片ID',
    quality TINYINT NOT NULL COMMENT '自评分数: 1=忘了 2=模糊 3=记住 4=秒答',
    ease_factor DOUBLE NOT NULL COMMENT '本次复习后的简易因子',
    review_interval INT NOT NULL COMMENT '本次复习后的间隔(天)',
    next_review_at DATETIME NOT NULL COMMENT '下次复习时间',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '复习时间',
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (flashcard_id) REFERENCES flashcards(id) ON DELETE CASCADE,
    INDEX idx_frl_user_id (user_id),
    INDEX idx_frl_flashcard_id (flashcard_id),
    INDEX idx_frl_next_review (next_review_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='闪卡复习记录表(SM-2)';

-- ===== 知识概念表 =====
CREATE TABLE IF NOT EXISTS knowledge_concepts (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '概念ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    name VARCHAR(200) NOT NULL COMMENT '概念名称',
    definition TEXT COMMENT '概念定义',
    importance_score DOUBLE DEFAULT 0.0 COMMENT '重要程度 1-10',
    document_count INT DEFAULT 0 COMMENT '涉及的文档数',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_kg_user_id (user_id),
    INDEX idx_kg_importance (importance_score)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识概念表';

-- ===== 概念-文档关联表 =====
CREATE TABLE IF NOT EXISTS concept_documents (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '关联ID',
    concept_id BIGINT NOT NULL COMMENT '概念ID',
    doc_id BIGINT NOT NULL COMMENT '文档ID',
    doc_uuid VARCHAR(64) COMMENT 'Milvus文档UUID',
    chunk_index INT COMMENT '具体切片索引',
    mention_text TEXT COMMENT '提及该概念的原文片段',
    relevance_score DOUBLE DEFAULT 1.0 COMMENT '概念在该文档中的相关度',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (concept_id) REFERENCES knowledge_concepts(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    INDEX idx_cd_concept_id (concept_id),
    INDEX idx_cd_doc_id (doc_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='概念-文档关联表';

-- ===== 概念关系表 =====
CREATE TABLE IF NOT EXISTS concept_relationships (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '关系ID',
    concept_id_a BIGINT NOT NULL COMMENT '源概念ID',
    concept_id_b BIGINT NOT NULL COMMENT '目标概念ID',
    relationship_type VARCHAR(50) NOT NULL COMMENT '关系类型: IS_A/PART_OF/RELATES_TO/PREREQUISITE/CONTRADICTS/APPLIES_TO',
    description TEXT COMMENT '关系描述',
    strength DOUBLE DEFAULT 1.0 COMMENT '关系强度 0.0-1.0',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (concept_id_a) REFERENCES knowledge_concepts(id) ON DELETE CASCADE,
    FOREIGN KEY (concept_id_b) REFERENCES knowledge_concepts(id) ON DELETE CASCADE,
    INDEX idx_cr_concept_a (concept_id_a),
    INDEX idx_cr_concept_b (concept_id_b)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='概念关系表';

-- ===== 文档大纲表 =====
CREATE TABLE IF NOT EXISTS document_outlines (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '大纲ID',
    doc_id BIGINT NOT NULL COMMENT '关联文档ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    doc_type VARCHAR(30) NOT NULL COMMENT '文档类型: TEXTBOOK/PAPER/NOTE/SLIDE/MANUAL/OTHER',
    doc_type_label VARCHAR(50) COMMENT '文档类型中文标签',
    outline_json LONGTEXT NOT NULL COMMENT '大纲JSON(树状结构含chunk范围映射)',
    version INT DEFAULT 1 COMMENT '版本号(用户编辑后递增)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_do_doc_id (doc_id),
    INDEX idx_do_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档大纲表';

-- ===== 文档文件夹表 =====
CREATE TABLE IF NOT EXISTS document_folders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '文件夹ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    name VARCHAR(100) NOT NULL COMMENT '文件夹名称',
    color VARCHAR(20) DEFAULT '#6366f1' COMMENT '颜色标签 (hex)',
    parent_id BIGINT DEFAULT NULL COMMENT '父文件夹ID (NULL=顶级)',
    sort_order INT DEFAULT 0 COMMENT '排序权重',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    INDEX idx_df_user_id (user_id),
    INDEX idx_df_parent_id (parent_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (parent_id) REFERENCES document_folders(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档文件夹表';

-- ===== 增量变更：documents 表新增 folder_id 列 =====
ALTER TABLE documents ADD COLUMN folder_id BIGINT DEFAULT NULL COMMENT '所属文件夹ID';
ALTER TABLE documents ADD FOREIGN KEY (folder_id) REFERENCES document_folders(id) ON DELETE SET NULL;

-- ===== 增量变更：documents 表新增 subject_type 列 =====
-- 已有数据库执行此语句安全（IF NOT EXISTS 不支持，用 IGNORE 跳过重复列错误）
ALTER TABLE documents ADD COLUMN subject_type VARCHAR(20) DEFAULT 'GENERAL' COMMENT '学科类型: ALGORITHM/MATH/PROGRAMMING/SCIENCE/THEORY/MEDICAL/HUMANITIES/GENERAL';

-- ===== 增量变更：flashcards 表新增 is_important 列 =====
ALTER TABLE flashcards ADD COLUMN is_important TINYINT DEFAULT 0 COMMENT '是否重要标记: 0=普通 1=重要';

-- ===== C3 自动准备：users 表新增 auto_prepare 列 =====
ALTER TABLE users ADD COLUMN auto_prepare TINYINT DEFAULT 1 COMMENT '是否自动准备学习材料: 0=关闭 1=开启';

-- ===== C3 自动准备：每日生成次数记录表 =====
CREATE TABLE IF NOT EXISTS auto_prepare_logs (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    doc_id BIGINT NOT NULL COMMENT '文档ID',
    prepare_type VARCHAR(20) NOT NULL COMMENT '生成类型: NOTE/FLASHCARD',
    status VARCHAR(20) DEFAULT 'COMPLETED' COMMENT '状态: COMPLETED/FAILED',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_date (user_id, created_at),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='自动准备日志表';

-- ===== 初始化示例数据 =====
-- 默认管理员账号: admin / admin123
INSERT IGNORE INTO users (username, email, password, display_name, status, role)
VALUES ('admin', 'admin@edumerge.com', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', '管理员', 1, 'ADMIN');

-- ===== 增量变更：quizzes 表新增 concept_id 列 =====
ALTER TABLE quizzes ADD COLUMN concept_id BIGINT DEFAULT NULL COMMENT '关联知识概念ID (用于Agent诊断)';
ALTER TABLE quizzes ADD INDEX idx_concept_id (concept_id);

-- ===== Agent 概念掌握度表 =====
CREATE TABLE IF NOT EXISTS concept_mastery (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    concept_id BIGINT NOT NULL COMMENT '概念ID',
    total_attempts INT DEFAULT 0 COMMENT '总答题次数',
    correct_count INT DEFAULT 0 COMMENT '正确次数',
    mastery_score DECIMAL(4,3) DEFAULT 0.0 COMMENT '掌握度 0.000-1.000',
    last_attempt_at DATETIME COMMENT '最近答题时间',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_cm_user_concept (user_id, concept_id),
    INDEX idx_cm_user_score (user_id, mastery_score),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (concept_id) REFERENCES knowledge_concepts(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent概念掌握度表';

-- ===== Agent 运行状态表（崩溃恢复） =====
CREATE TABLE IF NOT EXISTS agent_run_state (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    run_id VARCHAR(64) NOT NULL COMMENT '运行UUID',
    current_step VARCHAR(20) NOT NULL COMMENT '当前步骤: INIT/DIAGNOSE/PLAN/EXECUTE/DONE/ERROR',
    state_json LONGTEXT COMMENT 'AgentState JSON快照',
    status VARCHAR(20) DEFAULT 'PROCESSING' COMMENT 'PROCESSING/COMPLETED/ERROR',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    INDEX idx_ars_user_id (user_id),
    INDEX idx_ars_status (status),
    INDEX idx_ars_updated (updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Agent运行状态表';

-- ===== 用户已掌握错题表 =====
CREATE TABLE IF NOT EXISTS user_mastered_quizzes (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    quiz_id BIGINT NOT NULL COMMENT '测试题ID',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '掌握时间',
    UNIQUE KEY uk_user_quiz (user_id, quiz_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (quiz_id) REFERENCES quizzes(id) ON DELETE CASCADE,
    INDEX idx_umq_user_id (user_id),
    INDEX idx_umq_quiz_id (quiz_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户已掌握错题表';


-- ===== 讲解文稿(Lectures) 新功能表 =====
CREATE TABLE IF NOT EXISTS lectures (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '讲解文稿ID',
    user_id BIGINT NOT NULL COMMENT '所属用户ID',
    doc_id BIGINT NOT NULL COMMENT '所属文档ID',
    title VARCHAR(255) NOT NULL COMMENT '文稿标题',
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFTED' COMMENT 'DRAFTED|GENERATING|COMPLETE|PARTIAL|FAILED',
    target_minutes INT DEFAULT 10 COMMENT '目标时长(分钟)',
    tone VARCHAR(20) DEFAULT 'UNDERSTAND' COMMENT '讲解风格 UNDERSTAND|EXAM',
    exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道',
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='讲解文稿主表';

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='讲解文稿场景表';

-- ===== AI 模型清单（平台可配的模型注册表） =====
-- api_key_env 存的是“环境变量名”而不是 Key 本身，API Key 始终只存在于服务器 .env。
CREATE TABLE IF NOT EXISTS ai_models (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '模型ID',
    model_key VARCHAR(64) NOT NULL COMMENT '模型唯一标识（业务键）',
    display_name VARCHAR(64) NOT NULL COMMENT '用户可见名称',
    subtitle VARCHAR(128) COMMENT '用户可见说明',
    provider VARCHAR(32) NOT NULL DEFAULT 'DeepSeek' COMMENT '厂商名',
    base_url VARCHAR(255) NOT NULL COMMENT 'OpenAI 兼容接口地址',
    api_key_env VARCHAR(64) NOT NULL COMMENT 'API Key 所在环境变量名（不存明文）',
    model_name VARCHAR(128) NOT NULL COMMENT '真实模型ID',
    max_output_tokens INT NOT NULL DEFAULT 8192 COMMENT '单次最大输出tokens（用于裁剪）',
    capabilities VARCHAR(128) NOT NULL DEFAULT 'CHAT' COMMENT '能力集合 CHAT/TOOLS/VISION/SAMPLING（逗号分隔）',
    extra_params_json TEXT COMMENT '模型私有参数JSON（如 thinking，按模型隔离）',
    default_for VARCHAR(255) COMMENT '默认服务的任务类型（逗号分隔）',
    tier VARCHAR(16) NOT NULL DEFAULT 'BASIC' COMMENT '档位 BASIC/PLUS（为会员分级预留）',
    internal_only TINYINT NOT NULL DEFAULT 0 COMMENT '仅内部任务使用，用户不可选',
    enabled TINYINT NOT NULL DEFAULT 1 COMMENT '启用状态：0=停用，1=启用',
    sort_order INT NOT NULL DEFAULT 0 COMMENT '排序权重，越小越靠前',
    config_version INT NOT NULL DEFAULT 1 COMMENT '配置版本，变更时自增以失效实例缓存',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_model_key (model_key, deleted),
    INDEX idx_enabled (enabled, deleted)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI模型清单';

-- ===== 用户模型选择 =====
-- 只存用户“显式选择”：选择「跟随默认」时直接物理删除该行，不存空值。
-- task_type = 'DEFAULT' 表示用户全局默认，其余为任务级覆盖。
CREATE TABLE IF NOT EXISTS user_model_routing (
    id BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键',
    user_id BIGINT NOT NULL COMMENT '用户ID',
    task_type VARCHAR(32) NOT NULL COMMENT '任务类型 DEFAULT/OUTLINE/SLIDE_PAGE/CONTENT/FLASHCARD/EXAM/AGENT/VISION',
    model_key VARCHAR(64) NOT NULL COMMENT '选中的模型标识',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_user_task (user_id, task_type),
    INDEX idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户模型选择';

-- ═══════════════════════════════════════════════════════════
-- 补齐 migration_003~015 引入、此前 schema.sql 遗漏的表
-- 表结构取各迁移执行后的最终形态（含后续迁移追加的列/唯一键）
-- ═══════════════════════════════════════════════════════════

-- ===== 章节覆盖进度表 (migration_003) =====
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
    status VARCHAR(20) DEFAULT 'PENDING' COMMENT 'PENDING|GENERATING|PARTIAL|READY|FAILED',
    mastery INT DEFAULT 0 COMMENT '掌握度 0-100',
    last_generated_at DATETIME COMMENT '最近生成时间',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_doc_section (doc_id, section_id),
    INDEX idx_sc_user (user_id),
    INDEX idx_sc_status (status),
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='章节覆盖进度';

-- ===== 学习者长期记忆表 (migration_006) =====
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
    INDEX idx_lm_user_doc (user_id, doc_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习者长期记忆';

-- ===== 主观题批改记录表 (migration_008) =====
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
    INDEX idx_essay_user (user_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='主观题批改记录';

-- ===== 学习计划表 (migration_009, 无外键, 应用层级联删除) =====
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
    INDEX idx_plan_user (user_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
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
    INDEX idx_plan_item (plan_id),
    FOREIGN KEY (plan_id) REFERENCES study_plans(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习计划任务';

-- ===== 模拟考试会话表 (migration_010 + 012, 无外键) =====
CREATE TABLE IF NOT EXISTS exam_sessions (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL COMMENT '用户ID',
    title VARCHAR(200) DEFAULT NULL COMMENT '模考标题',
    exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道',
    total_questions INT DEFAULT 0 COMMENT '总题数',
    time_limit_minutes INT DEFAULT 30 COMMENT '限时(分钟)',
    quiz_ids_json JSON NULL COMMENT '组卷题目ID快照 [quizId,...] (migration_012)',
    answers_json JSON COMMENT '作答JSON [{quizId, selected, correct}]',
    score_percent DECIMAL(5,2) DEFAULT 0 COMMENT '正确率 0-100',
    report_json JSON COMMENT '考后分析报告JSON',
    status VARCHAR(16) DEFAULT 'IN_PROGRESS' COMMENT 'IN_PROGRESS|SUBMITTED',
    submitted_at DATETIME DEFAULT NULL,
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    deleted TINYINT DEFAULT 0,
    INDEX idx_exam_user (user_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='模拟考试会话';

-- ===== 演示文稿表 (migration_013 + 014 + 015, 无外键, 应用层级联删除) =====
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
    section_context TEXT NULL COMMENT '生成参数: 章节上下文 (migration_014)',
    start_chunk INT NULL COMMENT '生成参数: 起始chunk (migration_014)',
    end_chunk INT NULL COMMENT '生成参数: 结束chunk (migration_014)',
    quota_cost INT NOT NULL DEFAULT 0 COMMENT '消耗配额次数(页数)',
    deleted TINYINT DEFAULT 0 COMMENT '逻辑删除',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_slide_doc (doc_id, deleted),
    INDEX idx_slide_user (user_id, deleted),
    FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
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
    UNIQUE KEY uk_slide_page (slide_id, page_index, deleted),
    INDEX idx_page_slide (slide_id, page_index, deleted),
    FOREIGN KEY (slide_id) REFERENCES slides(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='演示文稿页表';

-- ═══════════════════════════════════════════════════════════
-- 增量变更：为「已用旧版 schema.sql 建库且未跑齐 migration」的存量库补列。
-- 全新库由上方 CREATE 语句直接建成最终形态，以下 ALTER 会因 Duplicate column 报错，
-- 与本文件既有的增量变更段同样依赖 sql.init.continue-on-error=true 吞掉重复错误。
-- ═══════════════════════════════════════════════════════════

-- users 表新增 role 列 (migration_002)
ALTER TABLE users ADD COLUMN role VARCHAR(20) DEFAULT 'USER' COMMENT '角色: USER/ADMIN';

-- documents 表新增应试模式列 (migration_003)
ALTER TABLE documents
  ADD COLUMN study_mode VARCHAR(20) DEFAULT 'UNDERSTAND' COMMENT '学习模式: UNDERSTAND|EXAM',
  ADD COLUMN exam_track VARCHAR(40) DEFAULT NULL COMMENT '考试赛道: KAOYAN_ZHUANYE|KAOGONG_GONGJI|CUSTOM|...',
  ADD COLUMN exam_date DATE DEFAULT NULL COMMENT '目标考试日期',
  ADD COLUMN suggested_exam_track VARCHAR(40) DEFAULT NULL COMMENT '分类器建议的考试赛道',
  ADD COLUMN suggested_study_mode VARCHAR(20) DEFAULT NULL COMMENT '分类器建议的学习模式';

-- chat_history 表新增导师模式列 (migration_004)
ALTER TABLE chat_history
  ADD COLUMN mode VARCHAR(20) DEFAULT NULL COMMENT '导师模式: EXPLAIN|SOCRATIC|EXAM',
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL COMMENT '聚焦章节ID',
  ADD COLUMN parts_json JSON DEFAULT NULL COMMENT '结构化 parts (Agent 工具结果、确认卡片等)';

-- flashcards 表新增章节/应试列 (migration_003)
ALTER TABLE flashcards
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id',
  ADD COLUMN exam_point VARCHAR(200) DEFAULT NULL COMMENT '考点名称',
  ADD COLUMN card_type VARCHAR(30) DEFAULT NULL COMMENT '卡片类型: DEFINITION|COMPARISON|CLOZE|MNEMONIC|PITFALL|APPLICATION',
  ADD COLUMN source_chunk_index INT DEFAULT NULL COMMENT '溯源chunk索引';

-- quizzes 表新增章节/应试/核验列 (migration_003 + 007)
ALTER TABLE quizzes
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id',
  ADD COLUMN exam_point VARCHAR(200) DEFAULT NULL COMMENT '考点名称',
  ADD COLUMN cognitive_level VARCHAR(20) DEFAULT NULL COMMENT '认知层级: remember|understand|apply|analyze',
  ADD COLUMN source_chunk_index INT DEFAULT NULL COMMENT '溯源chunk索引',
  ADD COLUMN verify_status VARCHAR(20) DEFAULT 'UNVERIFIED' COMMENT '校验状态: UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW',
  ADD COLUMN verify_reason VARCHAR(500) DEFAULT NULL COMMENT '核验说明: 存疑原因或核实备注',
  ADD COLUMN verified_at DATETIME DEFAULT NULL COMMENT '最近核验时间';

-- card_decks 表新增章节/学习模式列 (migration_003)
ALTER TABLE card_decks
  ADD COLUMN section_id VARCHAR(64) DEFAULT NULL COMMENT '大纲节点id',
  ADD COLUMN study_mode VARCHAR(20) DEFAULT NULL COMMENT '学习模式: UNDERSTAND|EXAM';

-- mind_maps / study_notes 放开 doc_id 并支持学科级 (migration_024)
ALTER TABLE mind_maps MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）';
ALTER TABLE mind_maps ADD COLUMN subject_id BIGINT NULL COMMENT '学科空间ID（学科级导图）' AFTER doc_id;
ALTER TABLE mind_maps ADD INDEX idx_subject_id (subject_id);

ALTER TABLE study_notes MODIFY COLUMN doc_id BIGINT NULL COMMENT '关联文档ID（学科级为 NULL）';
ALTER TABLE study_notes ADD COLUMN subject_id BIGINT NULL COMMENT '学科空间ID（学科级笔记）' AFTER doc_id;
ALTER TABLE study_notes ADD INDEX idx_subject_id (subject_id);

-- ═══════════════════════════════════════════════════════════
-- 设计债清理 (migration_025)：清除 document_chunks.milvus_id 死列
-- 向量对齐按 (document_id, chunk_index) 约定，Milvus 主键为 autoID，无需回写
-- ═══════════════════════════════════════════════════════════
ALTER TABLE document_chunks DROP COLUMN milvus_id;

-- ═══════════════════════════════════════════════════════════
-- 设计债清理 (migration_025)：为 006~024 系新表补齐外键（对齐老表级联策略）
-- 消除"应用层级联删除"遗漏导致的孤儿行；约束已存在时报错由 continue-on-error 吞掉
-- ═══════════════════════════════════════════════════════════
ALTER TABLE section_coverage ADD CONSTRAINT fk_sc_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE learner_memory ADD CONSTRAINT fk_lm_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE learner_memory ADD CONSTRAINT fk_lm_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE essay_submissions ADD CONSTRAINT fk_essay_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE essay_submissions ADD CONSTRAINT fk_essay_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE study_plans ADD CONSTRAINT fk_plan_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE study_plan_items ADD CONSTRAINT fk_plan_item FOREIGN KEY (plan_id) REFERENCES study_plans(id) ON DELETE CASCADE;
ALTER TABLE exam_sessions ADD CONSTRAINT fk_exam_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE slides ADD CONSTRAINT fk_slide_doc FOREIGN KEY (doc_id) REFERENCES documents(id) ON DELETE CASCADE;
ALTER TABLE slides ADD CONSTRAINT fk_slide_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE;
ALTER TABLE slide_pages ADD CONSTRAINT fk_slide_page_slide FOREIGN KEY (slide_id) REFERENCES slides(id) ON DELETE CASCADE;

-- ═══════════════════════════════════════════════════════════
-- 商业化：成本计量与权益 (migration_026)
-- usage_events 是成本流水，故意不加 users 外键——用户注销不应抹掉成本审计记录
-- ═══════════════════════════════════════════════════════════
CREATE TABLE IF NOT EXISTS usage_events (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id           BIGINT       NOT NULL COMMENT '用户ID',
    action            VARCHAR(32)  NOT NULL COMMENT 'QuotaKind：CHAT/QUIZ_GEN/LECTURE_GEN...',
    doc_id            BIGINT       NULL     COMMENT '关联文档ID（可为空）',
    model             VARCHAR(64)  NULL     COMMENT '实际调用的模型名',
    prompt_tokens     INT          NOT NULL DEFAULT 0 COMMENT '输入 token',
    completion_tokens INT          NOT NULL DEFAULT 0 COMMENT '输出 token',
    cost_micros       BIGINT       NOT NULL DEFAULT 0 COMMENT '成本（百万分之一元，1000000=¥1）',
    credits           INT          NOT NULL DEFAULT 0 COMMENT '本次预扣的权重（Phase B 回填，用于权重 vs 实算对账）',
    status            VARCHAR(16)  NOT NULL DEFAULT 'OK' COMMENT 'OK/FAILED（失败也消耗 token，必须记）',
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_ue_user_time (user_id, created_at),
    INDEX idx_ue_action_time (action, created_at),
    INDEX idx_ue_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AI 成本流水（token 级明细，成本看板唯一数据源）';

CREATE TABLE IF NOT EXISTS plans (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    code             VARCHAR(32)  NOT NULL COMMENT 'FREE/PRO_MONTH/PRO_QUARTER/PRO_YEAR/SPRINT_6M',
    name             VARCHAR(64)  NOT NULL,
    price_cent       INT          NOT NULL DEFAULT 0 COMMENT '价格（分）',
    duration_days    INT          NOT NULL DEFAULT 0 COMMENT '0=免费档',
    daily_credits    INT          NOT NULL DEFAULT 0 COMMENT '每日额度（credits）',
    max_docs         INT          NOT NULL DEFAULT 0 COMMENT '活跃文档上限',
    entitlements_json JSON        NULL     COMMENT '能力开关：{"lecture":true,"slides":true}',
    status           VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    sort_order       INT          NOT NULL DEFAULT 0,
    created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_plan_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='套餐定义';

CREATE TABLE IF NOT EXISTS user_entitlements (
    user_id    BIGINT      NOT NULL PRIMARY KEY,
    plan_code  VARCHAR(32) NOT NULL DEFAULT 'FREE',
    expire_at  DATETIME    NULL COMMENT 'NULL + FREE = 永久免费；付费档到期即降级',
    source     VARCHAR(32) NULL COMMENT 'PURCHASE/REDEEM/TRIAL/GIFT/ADMIN',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_ue_plan_expire (plan_code, expire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='用户权益（财务数据，必须落库，禁止只存 Redis）';

INSERT INTO plans (code, name, price_cent, duration_days, daily_credits, max_docs, entitlements_json, status, sort_order)
VALUES
    ('FREE',        '体验版',        0,     0,   30,  8,  '{"lecture":false,"slides":false,"exam":true,"essay":true}', 'ACTIVE', 10),
    ('PRO_MONTH',   '进阶 Pro 月卡', 2900,  30,  200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 20),
    ('PRO_QUARTER', '进阶 Pro 季卡', 6900,  90,  200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 30),
    ('PRO_YEAR',    '进阶 Pro 年卡', 19900, 365, 200, 50, '{"lecture":true,"slides":true,"exam":true,"essay":true}',  'ACTIVE', 40)
ON DUPLICATE KEY UPDATE
    name = VALUES(name),
    price_cent = VALUES(price_cent),
    duration_days = VALUES(duration_days),
    daily_credits = VALUES(daily_credits),
    max_docs = VALUES(max_docs),
    entitlements_json = VALUES(entitlements_json),
    sort_order = VALUES(sort_order);

-- ═══════════════════════════════════════════════════════════
-- 商业化 Phase B：兑换码 (migration_027)
-- 零资质验证付费意愿：used_count 条件自增防超发，(code,user_id) 唯一索引保幂等
-- ═══════════════════════════════════════════════════════════
CREATE TABLE IF NOT EXISTS redeem_codes (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    code          VARCHAR(32)  NOT NULL COMMENT '兑换码（大写，已剔除 0/O/1/I/L 等易混淆字符）',
    plan_code     VARCHAR(32)  NOT NULL COMMENT '兑换后授予的套餐',
    duration_days INT          NOT NULL COMMENT '赠送天数（与 plans.duration_days 解耦）',
    max_uses      INT          NOT NULL DEFAULT 1 COMMENT '可兑换总次数',
    used_count    INT          NOT NULL DEFAULT 0 COMMENT '已兑换次数',
    expire_at     DATETIME     NULL COMMENT '码自身失效时间；NULL = 永久',
    status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / DISABLED',
    batch_no      VARCHAR(32)  NULL COMMENT '批次号',
    note          VARCHAR(200) NULL COMMENT '备注',
    created_by    BIGINT       NULL COMMENT '生成人 userId',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_redeem_code (code),
    INDEX idx_redeem_status (status, created_at),
    INDEX idx_redeem_batch (batch_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='兑换码（Phase B 付费验证通道）';

CREATE TABLE IF NOT EXISTS redeem_records (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    code          VARCHAR(32) NOT NULL,
    user_id       BIGINT      NOT NULL,
    plan_code     VARCHAR(32) NOT NULL,
    granted_days  INT         NOT NULL,
    granted_until DATETIME    NOT NULL,
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_redeem_user (code, user_id),
    INDEX idx_redeem_rec_user (user_id, created_at),
    INDEX idx_redeem_rec_time (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='兑换流水（财务对账数据，不随用户注销删除）';

COMMIT;
