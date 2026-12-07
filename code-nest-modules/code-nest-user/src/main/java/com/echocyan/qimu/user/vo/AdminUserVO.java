package com.echocyan.qimu.user.vo;

/** 管理列表也不返回密码哈希或会话凭证。 */
public record AdminUserVO(Long id, String username, String nickname, String status) {
}
