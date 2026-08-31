package com.insurance.dtos;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record PolicyWriteRequest(String id, @NotBlank String categoryId, @NotBlank String name,
		@NotNull @Positive Double coverage, @NotNull @Positive Double premium,
		@NotNull @Positive Integer durationValue, @NotBlank String durationUnit,
		@NotNull @Positive Integer paymentIntervalMonths, @NotBlank String description, List<String> benefits,
		List<Long> purchaseDocumentTypeIds, List<Long> claimDocumentTypeIds) {
}
