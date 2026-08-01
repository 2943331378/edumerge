package com.edumerge.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 学习计划生成请求
 */
@Data
public class StudyPlanGenerateRequest {

    /** 每日可用时间(分钟), 默认60, 范围10-300 */
    @Min(10)
    @Max(300)
    private Integer dailyMinutes;

    /** 计划天数, 默认7, 范围3-21 */
    @Min(3)
    @Max(21)
    private Integer days;

    /** 目标考试日期, 可选, 默认取最近文档的 exam_date */
    @JsonFormat(pattern = "yyyy-MM-dd")
    private LocalDate targetDate;

    /** 指定文档ID列表, 可选, 不传则取用户全部文档 */
    private List<Long> docIds;
}
