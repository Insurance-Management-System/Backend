package com.insurance.dtos;

public record CustomerDto(String id, String name, String email, String phone, String aadhaar, String address,
		String joinedDate, boolean kycCompleted, String kycStatus) {
}
