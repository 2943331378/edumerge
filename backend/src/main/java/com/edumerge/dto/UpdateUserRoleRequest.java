package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class UpdateUserRoleRequest {

    @NotBlank(message = "role 必须为 ADMIN 或 USER")
    @Pattern(regexp = "ADMIN|USER", message = "role 必须为 ADMIN 或 USER")
    private String role;
}
