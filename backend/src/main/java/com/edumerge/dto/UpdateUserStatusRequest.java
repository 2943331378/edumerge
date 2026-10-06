package com.edumerge.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class UpdateUserStatusRequest {

    @NotNull(message = "status 必须为 0(禁用) 或 1(启用)")
    @Min(value = 0, message = "status 必须为 0(禁用) 或 1(启用)")
    @Max(value = 1, message = "status 必须为 0(禁用) 或 1(启用)")
    private Integer status;
}
