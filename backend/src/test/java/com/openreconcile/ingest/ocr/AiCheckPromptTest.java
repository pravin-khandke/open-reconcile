package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AiCheckPromptTest {
    @Test
    void system_prompt_asks_for_json_and_forbids_guessing() {
        assertThat(AiCheckPrompt.SYSTEM).contains("Return ONLY one JSON object").contains("Never invent a value")
                .contains("\"confidence\"").contains("\"warnings\"");
    }

    @Test
    void user_prompt_names_the_currency_and_day_order() {
        assertThat(AiCheckPrompt.user(new ExtractionHints("USD", 0.7))).contains("USD").contains("month first");
        assertThat(AiCheckPrompt.user(new ExtractionHints("INR", 0.7))).contains("INR").contains("day first");
    }

    @Test
    void prompt_is_stable_for_the_same_hints() {
        ExtractionHints h = new ExtractionHints("USD", 0.7);
        assertThat(AiCheckPrompt.user(h)).isEqualTo(AiCheckPrompt.user(h));
    }
}
