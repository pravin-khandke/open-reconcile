package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NonProposableMatchedRuleTest {
    private final NonProposableMatchedRule rule = new NonProposableMatchedRule();

    @Test
    void proposable_credit_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void return_entry_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.from(cleanApproved()).payment(
                new com.openreconcile.audit.SnapshotPayment(1, "STATEMENT", new java.math.BigDecimal("100.0000"), "USD",
                        java.time.LocalDate.of(2025, 1, 15), null, null, null, "Acme Traders", null, "APPROVED",
                        true, true, false, Set.of(), null)).build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.CRITICAL);
    }

    @Test
    void non_proposable_debit_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("PROPOSED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders", "PROPOSED", false, false, false,
                        Set.of(), null, null, null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "100.0000")
                .allocation(1, 10, "100.0000", "PROPOSED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.CRITICAL);
    }
}
