package com.edumerge.dto;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 更新学习计划任务状态请求
 */
@Data
public class UpdateStudyPlanItemRequest {

    @Pattern(regexp = "PENDING|DONE|SKIPPED", message = "状态必须为 PENDING/DONE/SKIPPED")
    private String status;
}
