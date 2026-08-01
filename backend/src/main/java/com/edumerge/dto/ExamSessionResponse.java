package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 模考会话响应 — 按阶段包含不同字段
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ExamSessionResponse {

    private Long id;
    private String title;
    private String examTrack;
    private Integer totalQuestions;
    private Integer timeLimitMinutes;

    /** 仅 create / getById(SUBMITTED) 返回 */
    private List<Map<String, Object>> quizzes;

    /** 仅 submit 后返回 */
    private List<Map<String, Object>> answers;

    private BigDecimal scorePercent;
    private Map<String, Object> report;
    private String status;
    private LocalDateTime submittedAt;
    private LocalDateTime createdAt;
}
