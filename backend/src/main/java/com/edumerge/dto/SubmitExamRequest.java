package com.edumerge.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 提交模考作答请求
 */
@Data
public class SubmitExamRequest {

    @NotNull(message = "作答列表不能为空")
    private List<ExamAnswerDto> answers;

    @Data
    public static class ExamAnswerDto {
        private Long quizId;
        private String selected;
    }
}
