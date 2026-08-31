package com.insurance.dtos;

import java.util.List;

public record ChatbotQueryResponse(
		String answer,
		List<ChatbotSourceDto> sources,
		String model,
		String embeddingModel,
		String answeredAt) {
}
