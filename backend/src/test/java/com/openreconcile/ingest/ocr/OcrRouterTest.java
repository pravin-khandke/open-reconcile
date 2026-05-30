package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.awt.image.BufferedImage;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OcrRouterTest {
    private final SettingsService settings = mock(SettingsService.class);
    private final CheckOcrEngine tesseract = mock(CheckOcrEngine.class);
    private final CheckOcrEngine ai = mock(CheckOcrEngine.class);
    private final OcrRouter router = new OcrRouter(settings, Map.of(OcrEngine.TESSERACT, tesseract, OcrEngine.AI, ai));

    @Test
    void default_route_is_tesseract() throws Exception {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("TESSERACT");
        CheckReadResult expected = new CheckReadResult(new CheckFields(null, null, null, null, null, Map.of(), java.util.Set.of(), java.util.List.of()), null);
        when(tesseract.read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(expected);
        assertThat(router.selected()).isEqualTo(OcrEngine.TESSERACT);
        assertThat(router.engine()).isSameAs(tesseract);
        assertThat(router.read(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), new ExtractionHints("USD", 0.7))).isSameAs(expected);
        verify(tesseract).read(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void setting_ai_selects_the_ai_route() throws Exception {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("AI");
        when(ai.id()).thenReturn("AI");
        assertThat(router.selected()).isEqualTo(OcrEngine.AI);
        assertThat(router.engine()).isSameAs(ai);
    }

    @Test
    void an_unknown_stored_value_falls_back_to_tesseract() {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("garbage");
        assertThat(router.selected()).isEqualTo(OcrEngine.TESSERACT);
    }

    @Test
    void status_reports_both_routes_without_a_missing_route_failing() {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("AI");
        when(tesseract.unavailableReason()).thenReturn("no tessdata");
        when(ai.unavailableReason()).thenReturn(null);
        OcrRouter onlyLocal = new OcrRouter(settings, Map.of(OcrEngine.TESSERACT, tesseract));
        OcrRouteStatus status = onlyLocal.status();
        assertThat(status.selectedEngine()).isEqualTo("AI");
        assertThat(status.tesseractAvailable()).isFalse();
        assertThat(status.tesseractReason()).isEqualTo("no tessdata");
        assertThat(status.aiConfigured()).isFalse();
        assertThat(status.aiReason()).contains("not installed");
    }

    @Test
    void unavailable_reason_comes_from_the_selected_route() {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("AI");
        when(ai.unavailableReason()).thenReturn("the AI model is not configured (set AI_API_KEY)");
        assertThat(router.unavailableReason()).contains("AI_API_KEY");
    }

    @Test
    void a_missing_route_refuses_to_read_with_a_clear_message() {
        when(settings.get(SettingKey.OCR_ENGINE)).thenReturn("AI");
        OcrRouter localOnly = new OcrRouter(settings, Map.of(OcrEngine.TESSERACT, tesseract));
        assertThat(localOnly.unavailableReason()).contains("AI OCR route is not available");
        assertThatThrownBy(() -> localOnly.read(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB),
                new ExtractionHints("USD", 0.7))).isInstanceOf(OcrException.class)
                .hasMessageStartingWith("OCR engine not available");
    }
}
