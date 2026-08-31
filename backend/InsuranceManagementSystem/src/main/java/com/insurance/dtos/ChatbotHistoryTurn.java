package com.insurance.dtos;

/** One prior turn of the conversation, sent back on each request so the chatbot service has
 * enough context for natural follow-up questions. The frontend keeps this trimmed to the last
 * few messages - see ChatbotWidget.jsx. */
public record ChatbotHistoryTurn(String role, String content) {
}
