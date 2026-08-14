package com.insurance.dtos;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ClaimSubmitRequest(@NotNull @Positive Double amount, @NotBlank String reason) {
}
