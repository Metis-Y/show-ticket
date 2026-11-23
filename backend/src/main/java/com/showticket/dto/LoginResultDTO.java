package com.showticket.dto;

import lombok.Data;

/**
 * 登录返回：access token（JWT，短命，请求鉴权用）+ refresh token（随机串，长命，换 access 用）
 */
@Data
public class LoginResultDTO {
    private String accessToken;
    private String refreshToken;
}