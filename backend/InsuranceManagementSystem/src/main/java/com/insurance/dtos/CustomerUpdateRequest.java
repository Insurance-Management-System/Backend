package com.insurance.dtos;

public record CustomerUpdateRequest(String name, String email, String phone, String address, String aadhaar, String pan) {
}
