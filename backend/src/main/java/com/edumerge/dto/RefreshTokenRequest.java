package com.edumerge.dto;

import lombok.Data;

@Data
public class RefreshTokenRequest {

    /** 兼容旧客户端；浏览器主路径从 HttpOnly Cookie 读取。 */
    private String refreshToken;
}
