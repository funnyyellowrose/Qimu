package com.echocyan.qimu.notification.dto;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;

/** 确切通知 ID 与本人详情取得的凭证。 */
public record ReadConfirmation(@NotNull Long id,@NotBlank String receipt) { }
