package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AiCheckParserTest {
    private static final ExtractionHints USD = new ExtractionHints("USD", 0.70);

    @Test
    void parses_a_complete_answer() throws Exception {
        String json = """
                {"payer":"Acme Trading Co","amount":"1250.00","date":"2025-09-28","chequeNo":"5521",
                 "micr":"021000021 12345 5521","memo":"Invoice 8841",
                 "confidence":{"payer":0.93,"amount":0.99,"date":0.9,"chequeNo":0.95,"micr":0.8},
                 "warnings":[]}
                """;
        CheckReadResult r = AiCheckParser.parse(json, USD);
        CheckFields f = r.fields();
        assertThat(r.memo()).isEqualTo("Invoice 8841");
        assertThat(f.payer()).isEqualTo("Acme Trading Co");
        assertThat(f.amount()).isEqualByComparingTo("1250.00");
        assertThat(f.date()).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(f.chequeNo()).isEqualTo("5521");
        assertThat(f.micr()).isEqualTo("021000021 12345 5521");
        assertThat(f.fieldConfidence()).containsEntry("payer", 0.93).containsEntry("amount", 0.99);
        assertThat(f.lowConfidenceFields()).isEmpty();
        assertThat(f.warnings()).isEmpty();
    }

    @Test
    void strips_markdown_fences_and_text_around_the_object() throws Exception {
        String answer = "Here is the result:\n```json\n{\"amount\":\"$1,250.00\",\"date\":\"2025-09-28\","
                + "\"confidence\":{\"amount\":0.99,\"date\":0.95}}\n```\nThank you";
        CheckReadResult r = AiCheckParser.parse(answer, USD);
        assertThat(r.fields().amount()).isEqualByComparingTo("1250.00");
        assertThat(r.fields().payer()).isNull();
        assertThat(r.fields().lowConfidenceFields()).contains("payer", "chequeNo", "micr");
    }

    @Test
    void missing_fields_are_flagged_missing() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"10.00\",\"confidence\":{\"amount\":0.9}}", USD);
        CheckFields f = r.fields();
        assertThat(f.isMissing("amount")).isFalse();
        assertThat(f.isMissing("date")).isTrue();
        assertThat(f.lowConfidenceFields()).containsExactlyInAnyOrder("payer", "date", "chequeNo", "micr");
    }

    @Test
    void low_confidence_fields_are_flagged_below_the_threshold() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"10.00\",\"confidence\":{\"amount\":0.55}}",
                new ExtractionHints("USD", 0.70));
        assertThat(r.fields().lowConfidenceFields()).contains("amount");
        assertThat(r.fields().fieldConfidence()).containsEntry("amount", 0.55);
    }
}
