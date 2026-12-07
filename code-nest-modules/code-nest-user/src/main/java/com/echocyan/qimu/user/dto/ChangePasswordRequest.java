package com.echocyan.qimu.user.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record ChangePasswordRequest(
        @NotNull @Pattern(regexp = "^[\\x20-\\x7E]{8,32}$") String oldPassword,
        @NotNull @Pattern(regexp = "^[\\x20-\\x7E]{8,32}$") String newPassword) {
    @Override
    public String toString() {
        return "ChangePasswordRequest[credentials=REDACTED]";
    }
}
