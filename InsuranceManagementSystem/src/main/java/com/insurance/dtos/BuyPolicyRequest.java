package com.insurance.dtos;

import jakarta.validation.constraints.NotBlank;

public record BuyPolicyRequest(@NotBlank String customerId, @NotBlank String policyId) {
}
