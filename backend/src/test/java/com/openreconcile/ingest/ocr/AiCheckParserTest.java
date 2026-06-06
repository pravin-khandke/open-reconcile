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

    @Test
    void a_present_field_without_confidence_is_treated_as_low_and_warned() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"10.00\",\"confidence\":{}}", USD);
        assertThat(r.fields().fieldConfidence()).containsEntry("amount", 0.5);
        assertThat(r.fields().lowConfidenceFields()).contains("amount");
        assertThat(r.fields().warnings()).anyMatch(w -> w.contains("no confidence for amount"));
    }

    @Test
    void confidence_is_clamped_to_zero_and_one() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"10.00\",\"confidence\":{\"amount\":5}}", USD);
        assertThat(r.fields().fieldConfidence()).containsEntry("amount", 1.0);
    }

    @Test
    void impossible_date_becomes_missing_and_warned() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"date\":\"2025-02-31\",\"confidence\":{\"date\":0.9}}", USD);
        assertThat(r.fields().date()).isNull();
        assertThat(r.fields().lowConfidenceFields()).contains("date");
        assertThat(r.fields().warnings()).anyMatch(w -> w.contains("not yyyy-MM-dd"));
    }

    @Test
    void non_iso_date_is_not_guessed() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"date\":\"28/09/2025\"}", USD);
        assertThat(r.fields().date()).isNull();
    }

    @Test
    void non_positive_amount_is_ignored() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"-5.00\"}", USD);
        assertThat(r.fields().amount()).isNull();
        assertThat(r.fields().warnings()).anyMatch(w -> w.contains("non-positive amount"));
        assertThat(AiCheckParser.parse("{\"amount\":\"0\"}", USD).fields().amount()).isNull();
    }

    @Test
    void amount_with_indian_grouping_is_parsed() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":\"1,25,000.50\"}", new ExtractionHints("INR", 0.7));
        assertThat(r.fields().amount()).isEqualByComparingTo(new BigDecimal("125000.50"));
    }

    @Test
    void invalid_check_number_is_ignored() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"chequeNo\":\"CHK-ABC\"}", USD);
        assertThat(r.fields().chequeNo()).isNull();
        assertThat(r.fields().warnings()).anyMatch(w -> w.contains("not a check number"));
    }

    @Test
    void numeric_check_number_is_accepted() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"chequeNo\":5521}", USD);
        assertThat(r.fields().chequeNo()).isEqualTo("5521");
    }

    @Test
    void non_json_answer_is_rejected() {
        assertThatThrownBy(() -> AiCheckParser.parse("not json at all", USD)).isInstanceOf(OcrException.class);
        assertThatThrownBy(() -> AiCheckParser.parse("", USD)).isInstanceOf(OcrException.class);
        assertThatThrownBy(() -> AiCheckParser.parse(null, USD)).isInstanceOf(OcrException.class);
        assertThatThrownBy(() -> AiCheckParser.parse("{\"amount\":", USD)).isInstanceOf(OcrException.class);
    }

    @Test
    void model_warnings_are_cleaned_and_capped() throws Exception {
        String json = "{\"amount\":\"10.00\",\"confidence\":{\"amount\":0.9},\"warnings\":[\"line one\\nline two\","
                + "\"\\n\\n\",\"" + "x".repeat(400) + "\"]}";
        CheckReadResult r = AiCheckParser.parse(json, USD);
        assertThat(r.fields().warnings()).anyMatch(w -> w.equals("line one line two"));
        assertThat(r.fields().warnings()).allMatch(w -> w.length() <= 300);
        assertThat(r.fields().warnings()).anyMatch(w -> w.length() == 300);
    }

    @Test
    void wrong_types_are_ignored_with_a_warning() throws Exception {
        CheckReadResult r = AiCheckParser.parse("{\"amount\":{\"value\":1},\"payer\":42,\"micr\":\"abc\"}", USD);
        assertThat(r.fields().amount()).isNull();
        assertThat(r.fields().payer()).isNull();
        assertThat(r.fields().micr()).isNull();
        assertThat(r.fields().warnings()).anyMatch(w -> w.contains("unexpected type"));
    }
}
