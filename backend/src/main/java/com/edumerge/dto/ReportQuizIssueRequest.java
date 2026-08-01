package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ReportQuizIssueRequest {
    /** 存疑原因 */
    @NotBlank(message = "存疑原因不能为空")
    @Size(max = 200, message = "存疑原因不能超过 200 字")
    private String reason;
}
