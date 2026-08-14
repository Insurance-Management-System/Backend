package com.insurance.dtos;

import java.time.LocalDate;

import com.insurance.entities.Gender;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;

public record CustomerKycRequest(
		@NotNull LocalDate dob,
		@NotNull Gender gender,
		@NotBlank String address,
		@NotBlank String city,
		@NotBlank String state,
		@NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "Pincode must be 6 digits") String pincode,
		@NotBlank @Pattern(regexp = "^[0-9]{12}$", message = "Aadhaar number must be 12 digits") String aadhaar,
		@NotBlank @Pattern(regexp = "^[A-Za-z]{5}[0-9]{4}[A-Za-z]$", message = "Invalid PAN format") String pan,
		@NotBlank String occupation,
		@NotNull @Positive Double annualIncome) {
}
