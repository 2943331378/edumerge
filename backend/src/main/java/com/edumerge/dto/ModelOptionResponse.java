package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 用户可选的 AI 模型选项。
 * 只暴露展示所需信息，不包含 baseUrl / 环境变量名等内部配置。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelOptionResponse {

    private String modelKey;

    private String displayName;

    private String subtitle;

    private String provider;

    /** 档位 BASIC/PLUS */
    private String tier;

    /** 能力标签（CHAT/TOOLS/VISION），前端据此在对应任务的下拉里做过滤 */
    private List<String> capabilities;
}
