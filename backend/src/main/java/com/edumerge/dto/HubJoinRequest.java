package com.edumerge.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class HubJoinRequest {

    @NotNull(message = "subjectId 不能为空")
    private Long subjectId;
}
