package com.edumerge.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.util.List;

/**
 * 创建模考会话请求
 */
@Data
public class CreateExamSessionRequest {

    /** 限定文档范围，为空则取用户全部文档的题目 */
    private List<Long> docIds;

    @Min(value = 10, message = "题量不能少于 10")
    @Max(value = 50, message = "题量不能超过 50")
    private Integer count = 20;

    @Min(value = 10, message = "时长不能少于 10 分钟")
    @Max(value = 90, message = "时长不能超过 90 分钟")
    private Integer minutes = 30;
}
