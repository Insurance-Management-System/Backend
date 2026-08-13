package com.insurance.dtos;

import jakarta.validation.constraints.NotBlank;

public record NotificationWriteRequest(@NotBlank String title, @NotBlank String message, @NotBlank String category,
		Long userId) {
}
