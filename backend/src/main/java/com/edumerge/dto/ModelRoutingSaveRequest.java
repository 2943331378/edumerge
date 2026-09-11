package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 保存用户模型选择的请求。
 * <p>整体覆盖语义：未出现在请求中的任务即「跟随默认」。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelRoutingSaveRequest {

    /** 全局默认模型标识；为空表示跟随平台默认 */
    private String defaultModelKey;

    /** 任务级覆盖：taskType -> modelKey；值为空表示该任务跟随默认 */
    private Map<String, String> taskOverrides;
}
