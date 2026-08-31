package com.insurance.controller;

import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.client.ChatbotServiceClient;
import com.insurance.dtos.ChatbotQueryRequest;
import com.insurance.dtos.ChatbotQueryResponse;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * The RAG chatbot. Available to both roles - {@code query} answers a question scoped to
 * whatever the caller is allowed to see (an admin sees everything in the IMS database; a
 * customer only sees shared reference data like the policy catalog plus their own customer
 * record, purchased policies, claims, payments and notifications). The role and customer
 * identity used for that scoping always come from the authenticated JWT
 * (CurrentUserAccessor), never from the request body, so it can't be spoofed by the client.
 */
@RestController
@RequestMapping("/api/chatbot")
@RequiredArgsConstructor
public class ChatbotController {

	private final ChatbotServiceClient chatbotServiceClient;
	private final CurrentUserAccessor currentUserAccessor;

	@PostMapping("/query")
	public ChatbotQueryResponse query(Authentication authentication, @Valid @RequestBody ChatbotQueryRequest request) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		boolean admin = currentUserAccessor.isAdmin(user);
		return chatbotServiceClient.query(request.message(), request.history(), admin ? "ADMIN" : "CUSTOMER",
				user.userId());
	}

	@PostMapping("/reindex")
	@PreAuthorize("hasRole('ADMIN')")
	public Map<String, Object> reindex() {
		return chatbotServiceClient.reindex();
	}

	@GetMapping("/health")
	@PreAuthorize("hasRole('ADMIN')")
	public Map<String, Object> health() {
		return chatbotServiceClient.health();
	}
}
