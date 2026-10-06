package com.edumerge.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class UpdateLectureQuotaRequest {

    @NotNull(message = "limit 必须为数字")
    private Integer limit;
}
