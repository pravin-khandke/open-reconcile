package com.openreconcile.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Says whether the optional AI features can run and why not. The API key is read from the environment
 * only ({@code AI_API_KEY}) and is never returned, stored in the settings table or written to a log.
 * The model and base URL come from {@code AI_MODEL} and {@code AI_BASE_URL}; any OpenAI compatible
 * endpoint can be used, for example a local Ollama server.
 */
@Component
public class AiAvailability {
    private final String apiKey;
    private final String model;
    private final String baseUrl;

    public AiAvailability(@Value("${app.ai.api-key:}") String apiKey,
                          @Value("${app.ai.model:gpt-4o-mini}") String model,
                          @Value("${app.ai.base-url:https://api.openai.com}") String baseUrl) {
        String key = apiKey == null ? "" : apiKey.trim();
        this.apiKey = "not-configured".equals(key) ? "" : key;
        this.model = model == null ? "" : model.trim();
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
    }

    /** True when an API key is present. No request is made to find out. */
    public boolean isConfigured() {
        return unavailableReason() == null;
    }

    /** Null when the AI route can be used, otherwise a short reason that names no secret. */
    public String unavailableReason() {
        if (apiKey.isEmpty()) return "the AI model is not configured (set AI_API_KEY)";
        if (model.isEmpty()) return "the AI model name is not configured (set AI_MODEL)";
        if (baseUrl.isEmpty()) return "the AI base URL is not configured (set AI_BASE_URL)";
        return null;
    }

    public String model() {
        return model;
    }

    public String baseUrl() {
        return baseUrl;
    }
}
