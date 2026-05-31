package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.ai.SpringAiGateway;
import java.awt.image.BufferedImage;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AiCheckEngineTest {
    private static final ExtractionHints HINTS = new ExtractionHints("USD", 0.70);

    @Test
    void reads_a_page_through_the_gateway_and_parses_the_answer() throws Exception {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn(null);
        when(availability.model()).thenReturn("test-model");
        when(gateway.completeWithImage(anyString(), anyString(), any(byte[].class), eq("image/png")))
                .thenReturn("{\"amount\":\"1250.00\",\"date\":\"2025-09-28\",\"chequeNo\":\"5521\","
                        + "\"confidence\":{\"amount\":0.99,\"date\":0.95,\"chequeNo\":0.9}}");
        AiCheckEngine engine = new AiCheckEngine(availability, gateway);

        CheckReadResult r = engine.read(new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), HINTS);

        assertThat(r.fields().amount()).isEqualByComparingTo("1250.00");
        assertThat(r.fields().date()).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(engine.model()).isEqualTo("test-model");
        assertThat(engine.id()).isEqualTo("AI");
        ArgumentCaptor<byte[]> image = ArgumentCaptor.forClass(byte[].class);
        verify(gateway).completeWithImage(eq(AiCheckPrompt.SYSTEM), anyString(), image.capture(), eq("image/png"));
        assertThat(image.getValue().length).isGreaterThan(8);
        assertThat(image.getValue()[0]).isEqualTo((byte) 0x89);   // PNG signature
    }

    @Test
    void unavailable_route_fails_without_calling_the_gateway() {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn("the AI model is not configured (set AI_API_KEY)");
        AiCheckEngine engine = new AiCheckEngine(availability, gateway);

        assertThat(engine.unavailableReason()).contains("AI_API_KEY");
        assertThatThrownBy(() -> engine.read(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), HINTS))
                .isInstanceOf(OcrException.class).hasMessageStartingWith("OCR engine not available");
        verify(gateway, never()).completeWithImage(anyString(), anyString(), any(), anyString());
    }

    @Test
    void gateway_failure_becomes_an_ocr_exception_that_is_not_a_timeout() {
        AiAvailability availability = mock(AiAvailability.class);
        SpringAiGateway gateway = mock(SpringAiGateway.class);
        when(availability.unavailableReason()).thenReturn(null);
        when(gateway.completeWithImage(anyString(), anyString(), any(), anyString()))
                .thenThrow(new AiCallException("the AI model call failed (TimeoutException)"));
        AiCheckEngine engine = new AiCheckEngine(availability, gateway);

        assertThatThrownBy(() -> engine.read(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), HINTS))
                .isInstanceOfSatisfying(OcrException.class, e -> {
                    assertThat(e.getMessage()).contains("AI OCR failed");
                    assertThat(e.isTimeout()).isFalse();
                });
    }
}
