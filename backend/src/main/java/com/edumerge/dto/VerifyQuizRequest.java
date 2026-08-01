package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class VerifyQuizRequest {
    /** 核验状态: UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW */
    @NotBlank(message = "核验状态不能为空")
    @Pattern(regexp = "UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW", message = "非法的核验状态")
    private String status;

    /** 核验备注(可选) */
    @Size(max = 500, message = "核验备注不能超过 500 字")
    private String note;
}
