package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.TestSnapshots.cleanProposed;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaymentStatusMismatchRuleTest {
    private final PaymentStatusMismatchRule rule = new PaymentStatusMismatchRule();

    @Test
    void approved_event_with_proposed_payment_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders", "PROPOSED", false, true, false,
                        java.util.Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.CRITICAL);
    }

    @Test
    void proposed_event_with_proposed_payment_is_clean() {
        assertThat(evaluate(rule, cleanProposed())).isEmpty();
    }

    @Test
    void linked_event_with_approved_payment_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("LINKED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders", "APPROVED", false, true, false,
                        java.util.Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "100.0000")
                .allocation(1, 10, "100.0000", "PROPOSED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void approved_event_with_approved_payment_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }
}
