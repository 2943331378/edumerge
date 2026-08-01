package com.edumerge.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学习计划任务响应
 */
@Data
public class StudyPlanItemResponse {

    private Long id;
    private Integer dayIndex;
    private Integer sortOrder;
    private Long docId;
    private String conceptName;
    private String activityType;
    private String title;
    private Integer estimatedMinutes;
    private String status;
    private LocalDateTime completedAt;
}
