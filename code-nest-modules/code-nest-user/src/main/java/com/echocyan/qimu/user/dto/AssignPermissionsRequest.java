package com.echocyan.qimu.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record AssignPermissionsRequest(@NotNull @Size(max = 100) Set<@NotBlank @Size(max = 64) String> permissionCodes) {
}
