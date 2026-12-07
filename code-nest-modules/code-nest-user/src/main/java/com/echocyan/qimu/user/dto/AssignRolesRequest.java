package com.echocyan.qimu.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record AssignRolesRequest(@NotNull @Size(max = 20) Set<@NotBlank @Size(max = 48) String> roleCodes) {
}
