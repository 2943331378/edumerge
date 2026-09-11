-- ===== EduMerge 迁移 020：AI 模型清单 + 用户模型选择 =====
-- 该功能对应的表此前只存在于 schema.sql，老库升级时需要单独补齐。
-- 说明：模型清单由平台运维维护（用户端只做“选择”，不做“接入”）。

USE edumerge;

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
