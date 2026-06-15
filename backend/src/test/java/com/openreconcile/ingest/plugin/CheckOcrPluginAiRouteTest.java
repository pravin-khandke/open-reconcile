package com.openreconcile.ingest.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.ai.SpringAiGateway;
import com.openreconcile.ingest.IngestTestBase;
import com.openreconcile.ingest.ocr.CheckImages;
import com.openreconcile.ingest.ocr.OcrService;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class CheckOcrPluginAiRouteTest extends IngestTestBase {
    @Autowired CheckOcrPlugin plugin;
    @Autowired OcrService ocr;
    @MockitoBean SpringAiGateway gateway;
    @MockitoBean AiAvailability availability;

    @BeforeEach
    void aiReady() {
        when(availability.unavailableReason()).thenReturn(null);
        when(availability.model()).thenReturn("test-vision");
        settings.set(SettingKey.OCR_ENGINE, "AI", "test");
    }

    private ParseResult parse(byte[] bytes) throws ParseException {
        return plugin.parse(new ByteArrayInputStream(bytes), new ParseContext(Map.of("currency", "USD")));
    }

    private static String answer(String amount, double amountConfidence) {
        return "{\"payer\":\"Acme Trading Co\",\"amount\":\"" + amount + "\",\"date\":\"2025-09-28\","
                + "\"chequeNo\":\"5521\",\"micr\":\"021000021 12345 5521\",\"memo\":\"Invoice 8841\","
                + "\"confidence\":{\"payer\":0.93,\"amount\":" + amountConfidence + ",\"date\":0.95,"
                + "\"chequeNo\":0.94,\"micr\":0.88},\"warnings\":[]}";
    }

    @Test
    void ai_route_reads_a_check_and_marks_the_engine() throws Exception {
        when(gateway.completeWithImage(anyString(), anyString(), any(byte[].class), eq("image/png")))
                .thenReturn(answer("1250.00", 0.99));
        ParseResult r = parse(CheckImages.png(CheckImages.us()));
        assertThat(r.payments()).hasSize(1);
        PaymentRecord p = r.payments().get(0);
        assertThat(p.amount()).isEqualByComparingTo("1250.00");
        assertThat(p.date()).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(p.chequeNo()).isEqualTo("5521");
        assertThat(p.payer()).isEqualTo("Acme Trading Co");
        assertThat(p.direction()).isEqualTo(Direction.CREDIT);
        assertThat(p.narration()).contains("Invoice 8841").contains("021000021");
        assertThat(p.attributes()).containsEntry("ocr.engine", "AI").containsEntry("ocr.page", "1")
                .doesNotContainKey("ocr.manual_entry").doesNotContainKey("ocr.low.amount");
        assertThat(Double.parseDouble(p.attributes().get("ocr.confidence.amount"))).isEqualTo(0.99);
    }
}
