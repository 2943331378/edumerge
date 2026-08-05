package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 模拟考试会话实体
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("exam_sessions")
public class ExamSession {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String title;
    private String examTrack;
    private Integer totalQuestions;
    private Integer timeLimitMinutes;

    /** JSON: 组卷题目ID快照 [quizId,...]，交卷时校验作答集合 */
    private String quizIdsJson;

    /** JSON: [{quizId, selected, correct}] */
    private String answersJson;

    private BigDecimal scorePercent;

    /** JSON: 考后分析报告 */
    private String reportJson;

    /** IN_PROGRESS | SUBMITTED */
    private String status;

    private LocalDateTime submittedAt;
    private LocalDateTime createdAt;

    @TableLogic
    private Integer deleted;
}
