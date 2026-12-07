package com.echocyan.qimu.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 用户登录请求参数。
 *
 * @param username 用户名
 * @param password 登录密码
 */
public record LoginRequest(@NotBlank @Pattern(regexp = "^[A-Za-z0-9_]{4,20}$") String username,
                           @NotBlank @Pattern(regexp = "^[\\x20-\\x7E]{1,32}$") String password) {
    @Override
    public String toString() {
        return "LoginRequest[credentials=REDACTED]";
    }
}

