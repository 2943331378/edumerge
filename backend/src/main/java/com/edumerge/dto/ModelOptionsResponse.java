package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 模型选择界面所需的全部元数据。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ModelOptionsResponse {

    /** 用户自选模型开关是否开启；关闭时前端应隐藏入口 */
    private Boolean enabled;

    /** 可选模型清单 */
    private List<ModelOptionResponse> models;

    /** 可配置的任务维度 */
    private List<ModelTaskOptionResponse> tasks;
}
