package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.SnapshotPayment;
import com.openreconcile.audit.TestSnapshots;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LowOcrConfidenceRuleTest {
    private final LowOcrConfidenceRule rule = new LowOcrConfidenceRule();

    private static SnapshotPayment ocrPayment(Set<String> low) {
        return new SnapshotPayment(1, "CHECK_OCR", new BigDecimal("100.0000"), "USD", LocalDate.of(2025, 1, 15),
                null, null, "5521", "Acme Traders", null, "APPROVED", false, true, false, low, "alice");
    }

    @Test
    void approved_match_acknowledging_low_fields_is_clean() {
        assertThat(evaluate(rule, TestSnapshots.from(cleanApproved()).acknowledgedLowConfidence(true)
                .payment(ocrPayment(Set.of("amount"))).build())).isEmpty();
    }

    @Test
    void approved_match_without_acknowledgement_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved())
                .payment(ocrPayment(Set.of("amount", "date"))).build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.detail()).contains("amount, date");
        });
    }

    @Test
    void pending_match_with_low_fields_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(TestSnapshots.cleanProposed())
                .payment(ocrPayment(Set.of("chequeNo"))).build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void no_low_fields_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }
}
