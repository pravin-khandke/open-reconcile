package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvoiceOverAllocatedRuleTest {
    private final InvoiceOverAllocatedRule rule = new InvoiceOverAllocatedRule();

    private static MatchSnapshot approved(long historyId, long proposalId, long paymentId, String amount, String event) {
        return TestSnapshots.match().historyId(historyId).proposalId(proposalId).event(event)
                .payment(paymentId, amount, "USD", "2025-01-15", "Acme Traders", "APPROVED".equals(event) ? "APPROVED" : "PROPOSED",
                        false, true, false, java.util.Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(paymentId, 10, amount, "APPROVED".equals(event) ? "CONFIRMED" : "PROPOSED").build();
    }

    @Test
    void two_approved_payments_above_the_invoice_are_critical() {
        List<FindingDraft> out = evaluate(rule, approved(1, 1, 1, "60.0000", "APPROVED"),
                approved(2, 2, 2, "60.0000", "APPROVED"));
        assertThat(out).isNotEmpty();
        assertThat(out).allSatisfy(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.invoiceId()).isEqualTo(10L);
        });
    }

    @Test
    void approved_and_proposed_total_within_amount_is_clean() {
        assertThat(evaluate(rule, approved(1, 1, 1, "60.0000", "APPROVED"),
                approved(2, 2, 2, "40.0000", "PROPOSED"))).isEmpty();
    }

    @Test
    void proposed_duplicates_are_not_treated_as_money() {
        assertThat(evaluate(rule, approved(1, 1, 1, "100.0000", "PROPOSED"),
                approved(2, 2, 2, "100.0000", "PROPOSED"))).isEmpty();
    }

    @Test
    void approved_total_equal_to_invoice_is_clean() {
        assertThat(evaluate(rule, approved(1, 1, 1, "60.0000", "APPROVED"),
                approved(2, 2, 2, "40.0000", "APPROVED"))).isEmpty();
    }
}
