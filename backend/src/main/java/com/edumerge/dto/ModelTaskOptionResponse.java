package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 可选择模型的任务维度（前端渲染每个功能的下拉框）。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelTaskOptionResponse {

    /** 任务类型代码，如 CONTENT / AGENT */
    private String taskType;

    /** 展示名，如「笔记与测验」 */
    private String label;

    /** 该任务对模型的硬性能力要求，前端据此置灰不满足的选项；无要求时为 null */
    private String requiredCapability;

    /** 平台默认模型标识 */
    private String platformDefaultModelKey;
}
