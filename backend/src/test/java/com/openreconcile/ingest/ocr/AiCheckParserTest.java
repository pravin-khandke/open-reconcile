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
}
