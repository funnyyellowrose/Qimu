package com.echocyan.qimu.user.vo;

import java.util.List;

public record AccessVO(List<String> roles, List<String> permissions) {
}
