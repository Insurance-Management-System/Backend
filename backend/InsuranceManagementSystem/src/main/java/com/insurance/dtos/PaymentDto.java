package com.insurance.dtos;

public record PaymentDto(String id, String customerId, String policyId, String customerPolicyId, Double amount,
		String date, String status, String dueDate) {
}
