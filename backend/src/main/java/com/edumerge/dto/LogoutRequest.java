package com.edumerge.dto;

import lombok.Data;

/** 登出请求：refreshToken 可选（一并拉黑），access token 从 Authorization 头获取 */
@Data
public class LogoutRequest {

    private String refreshToken;
}
