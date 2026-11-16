package com.openreconcile.audit.ai;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import com.openreconcile.audit.TestSnapshots;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AiAuditInputTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void builds_a_compact_summary_of_the_match() throws Exception {
        String text = AiAuditInput.json(List.of(cleanApproved()));
        JsonNode root = JSON.readTree(text);
        assertThat(root.isArray()).isTrue();
        JsonNode m = root.get(0);
        assertThat(m.path("historyId").asLong()).isEqualTo(1);
        assertThat(m.path("proposalId").asLong()).isEqualTo(1);
        assertThat(m.path("event").asText()).isEqualTo("APPROVED");
        assertThat(m.path("payments").get(0).path("id").asLong()).isEqualTo(1);
        assertThat(m.path("payments").get(0).path("amount").asText()).isEqualTo("100.0000");
        assertThat(m.path("invoices").get(0).path("number").asText()).isEqualTo("INV-1");
        assertThat(m.path("invoices").get(0).path("customerName").asText()).isEqualTo("Acme Traders");
        assertThat(m.path("allocations").get(0).path("amount").asText()).isEqualTo("100.0000");
        assertThat(m.path("confirmation").path("overpayment").asBoolean()).isFalse();
        assertThat(m.path("settings").path("dateWindowDays").asInt()).isEqualTo(30);
    }

    @Test
    void long_narration_is_shortened() throws Exception {
        MatchSnapshot m = TestSnapshots.from(cleanApproved()).payment(new SnapshotPayment(1, "STATEMENT",
                new BigDecimal("100.0000"), "USD", LocalDate.of(2025, 1, 15), null, null, null, "Acme Traders",
                "N".repeat(900), "APPROVED", false, true, false, Set.of("amount"), "alice")).build();
        JsonNode root = JSON.readTree(AiAuditInput.json(List.of(m)));
        JsonNode p = root.get(0).path("payments").get(0);
        assertThat(p.path("narration").asText()).hasSize(300);
        assertThat(p.path("lowOcrFields").get(0).asText()).isEqualTo("amount");
    }

    @Test
    void empty_input_is_an_empty_array() {
        assertThat(AiAuditInput.json(List.of())).isEqualTo("[]");
    }

    @Test
    void confirmation_flags_are_carried() throws Exception {
        MatchSnapshot m = TestSnapshots.from(cleanApproved()).confirmedOverpayment(true).acknowledgedLowConfidence(true).build();
        JsonNode c = JSON.readTree(AiAuditInput.json(List.of(m))).get(0).path("confirmation");
        assertThat(c.path("overpayment").asBoolean()).isTrue();
        assertThat(c.path("lowConfidenceAcknowledged").asBoolean()).isTrue();
        assertThat(c.path("underpayment").asBoolean()).isFalse();
    }
}
