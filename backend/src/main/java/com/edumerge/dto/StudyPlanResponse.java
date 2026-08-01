package com.edumerge.dto;

import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 学习计划响应
 */
@Data
public class StudyPlanResponse {

    private Long id;
    private String title;
    private LocalDate targetDate;
    private Integer dailyMinutes;
    private Integer days;
    private LocalDateTime createdAt;
    private List<StudyPlanItemResponse> items;
}
