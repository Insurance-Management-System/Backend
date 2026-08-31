package com.insurance.dtos;

/** A single retrieved record the chatbot's answer was grounded in, surfaced in the UI so the
 * user can see roughly where an answer came from (e.g. "policies", "claims"). */
public record ChatbotSourceDto(String id, String table, String snippet) {
}
