package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AI 模型清单实体（平台可配的模型注册表）。
 *
 * <p>注意：{@code apiKeyEnv} 存的是环境变量名，不是 API Key 本身，
 * Key 始终只存在于服务器 .env 中。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("ai_models")
public class AiModel {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 模型唯一标识（业务键） */
    private String modelKey;

    /** 用户可见名称 */
    private String displayName;

    /** 用户可见说明 */
    private String subtitle;

    private String provider;

    /** OpenAI 兼容接口地址 */
    private String baseUrl;

    /** API Key 所在环境变量名（不存明文） */
    private String apiKeyEnv;

    /** 真实模型 ID */
    private String modelName;

    /** 单次最大输出 tokens（用于裁剪） */
    private Integer maxOutputTokens;

    /** 能力集合，逗号分隔：CHAT/TOOLS/VISION/SAMPLING */
    private String capabilities;

    /** 模型私有参数 JSON，如 {"thinking":{"type":"enabled","budget_tokens":256}} */
    private String extraParamsJson;

    /** 默认服务的任务类型，逗号分隔 */
    private String defaultFor;

    /** 档位 BASIC/PLUS（为会员分级预留） */
    private String tier;

    /** 仅内部任务使用，用户不可选：0=否，1=是 */
    private Integer internalOnly;

    /** 启用状态：0=停用，1=启用 */
    private Integer enabled;

    /** 排序权重，越小越靠前 */
    private Integer sortOrder;

    /** 配置版本，变更时自增以失效实例缓存 */
    private Integer configVersion;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
