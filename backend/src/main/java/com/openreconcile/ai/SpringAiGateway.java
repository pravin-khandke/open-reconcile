package com.openreconcile.ai;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;

/**
 * The one place the application calls a model. Both AI features go through Spring AI's {@link ChatClient}:
 * the AI OCR route sends a page image with a text instruction, and the AI match audit sends a text summary
 * of matches. Keeping the call behind this small interface makes the features testable without a network.
 *
 * <p>The model, base URL and key come from Spring AI's OpenAI configuration (see application.yml). Any
 * OpenAI compatible server works by setting {@code AI_BASE_URL}; {@code AI_API_KEY} must still be set.
 */
@Component
public class SpringAiGateway {
    private final ChatClient chatClient;
}
