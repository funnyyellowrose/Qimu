package com.echocyan.qimu.user.vo;

import java.util.List;

public record RoleVO(Long id, String code, String name, List<String> permissionCodes) {
}
