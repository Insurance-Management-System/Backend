package com.insurance.dtos;

public record NotificationDto(String id, String title, String message, String createdAt, String category,
		String priority, String recipientRole, boolean read, String relatedEntityId) {
}
