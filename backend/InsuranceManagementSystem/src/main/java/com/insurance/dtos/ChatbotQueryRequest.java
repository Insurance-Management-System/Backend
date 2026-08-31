package com.insurance.dtos;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatbotQueryRequest(
		@NotBlank @Size(max = 2000) String message,
		List<ChatbotHistoryTurn> history) {
}
