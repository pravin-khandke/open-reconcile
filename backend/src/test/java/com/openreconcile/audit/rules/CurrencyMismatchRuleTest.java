package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class CurrencyMismatchRuleTest {
    private final CurrencyMismatchRule rule = new CurrencyMismatchRule();

    @Test
    void same_currency_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void different_currencies_are_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "INR", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.paymentId()).isEqualTo(1L);
            assertThat(f.invoiceId()).isEqualTo(10L);
        });
    }

    @Test
    void every_allocation_with_a_mismatch_is_reported() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "50.0000", "INR", "2025-01-01", "2025-01-20", "0.0000")
                .invoice(11, "INV-2", "Acme Traders", "50.0000", "EUR", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "50.0000", "CONFIRMED")
                .allocation(1, 11, "50.0000", "CONFIRMED").build());
        assertThat(out).hasSize(2);
    }
}
