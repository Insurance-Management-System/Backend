package com.insurance.dtos;

public record PurchasedPolicyDto(String id, String policyId, String customerId, String startDate, String endDate,
		String status, Integer totalInstallments, Integer paidInstallments, String nextDueDate) {
}
