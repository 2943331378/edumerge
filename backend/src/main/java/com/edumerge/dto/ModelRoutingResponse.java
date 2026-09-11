package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 用户当前的模型选择。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelRoutingResponse {

    /** 用户自选模型开关是否开启 */
    private Boolean enabled;

    /** 用户全局默认模型；null 表示跟随平台默认 */
    private String defaultModelKey;

    /** 任务级覆盖：taskType -> modelKey，只含用户显式指定的项 */
    private Map<String, String> taskOverrides;

    /**
     * 每个任务实际生效的模型标识（已包含降级结果）。
     * 用于前端展示「当前使用」，让用户能看出自己的选择是否真的生效。
     */
    private Map<String, String> effectiveModelKeys;

    /** 用户曾选择、但当前已下架或不可用的模型标识，前端提示「已下线」 */
    private List<String> unavailableModelKeys;
}
