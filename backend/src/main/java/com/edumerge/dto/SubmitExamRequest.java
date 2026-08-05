package com.edumerge.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 提交模考作答请求
 */
@Data
public class SubmitExamRequest {

    @NotNull(message = "作答列表不能为空")
    @Size(max = 100, message = "作答数量超出上限")
    private List<ExamAnswerDto> answers;

    @Data
    public static class ExamAnswerDto {
        @NotNull(message = "题目ID不能为空")
        private Long quizId;

        @Size(max = 2000, message = "作答内容超长")
        private String selected;
    }
}
