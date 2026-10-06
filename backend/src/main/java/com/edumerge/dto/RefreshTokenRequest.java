package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class RefreshTokenRequest {

    @NotBlank(message = "缺少 refreshToken")
    private String refreshToken;
}
