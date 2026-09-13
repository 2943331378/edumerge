package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("quiz_attempts")
public class QuizAttempt {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Long docId;
    private Long subjectId; // 学科级卡组的答题记录有值（此时 docId 为 NULL）
    private Long deckId;

    /** QUIZ=正式测验 | REVIEW=错题回顾 */
    private String attemptType;

    private Integer totalQuestions;
    private Integer correctCount;
    private Double scorePercent;

    /** JSON: [{quizId, selectedAnswer, correct}] */
    private String answerDetails;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
