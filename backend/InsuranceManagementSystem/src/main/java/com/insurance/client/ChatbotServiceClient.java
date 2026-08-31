package com.insurance.client;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.dtos.ChatbotQueryResponse;

/**
 * Talks to the chatbot-service (Python, RAG over the IMS database via OpenRouter + a vector
 * database). This service never touches MongoDB or the auth/payment microservices' own
 * databases - only the IMS ("monolith") data ims-backend itself owns - so this client, like
 * DocumentServiceClient, is the sole way the frontend reaches it: the caller's role and
 * customer id are resolved server-side from the JWT (see ChatbotController) and never trusted
 * from the request body, so a customer can never widen the chatbot's view of the data past
 * their own records.
 */
@Component
public class ChatbotServiceClient {

	@Value("${chatbot.service.url}")
	private String chatbotServiceUrl;

	public ChatbotQueryResponse query(String message, Object history, String role, Long userId) {
		Map<String, Object> payload = new java.util.LinkedHashMap<>();
		payload.put("message", message);
		payload.put("history", history == null ? java.util.List.of() : history);
		payload.put("role", role);
		payload.put("userId", userId);
		try {
			return RestClient.create(chatbotServiceUrl).post()
					.uri("/chat")
					.body(payload)
					.retrieve()
					.body(ChatbotQueryResponse.class);
		} catch (RuntimeException ex) {
			throw new InvalidRequestException("The chatbot is temporarily unavailable. Please try again shortly.");
		}
	}

	@SuppressWarnings("unchecked")
	public Map<String, Object> reindex() {
		try {
			return RestClient.create(chatbotServiceUrl).post()
					.uri("/ingest")
					.retrieve()
					.body(Map.class);
		} catch (RuntimeException ex) {
			throw new InvalidRequestException("Could not rebuild the chatbot's knowledge base right now. Please try again shortly.");
		}
	}

	@SuppressWarnings("unchecked")
	public Map<String, Object> health() {
		try {
			return RestClient.create(chatbotServiceUrl).get()
					.uri("/health")
					.retrieve()
					.body(Map.class);
		} catch (RuntimeException ex) {
			throw new InvalidRequestException("The chatbot service is unavailable.");
		}
	}
}
