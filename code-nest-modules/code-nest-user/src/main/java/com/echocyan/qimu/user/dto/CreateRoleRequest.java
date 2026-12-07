package com.echocyan.qimu.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateRoleRequest(@NotBlank @Pattern(regexp = "^[A-Z][A-Za-z0-9_]{2,47}$") String code,
                                @NotBlank @Size(max = 64) String name) {
}
