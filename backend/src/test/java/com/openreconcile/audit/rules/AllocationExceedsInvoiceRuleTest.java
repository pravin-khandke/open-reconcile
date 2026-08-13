package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class AllocationExceedsInvoiceRuleTest {
    private final AllocationExceedsInvoiceRule rule = new AllocationExceedsInvoiceRule();

    @Test
    void allocation_equal_to_invoice_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void two_payments_allocated_above_the_invoice_are_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("MULTI_PAYMENT")
                .payment(1, "60.0000", "USD", "2025-01-15", "Acme Traders")
                .payment(2, "60.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "60.0000", "CONFIRMED")
                .allocation(2, 10, "60.0000", "CONFIRMED").build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.invoiceId()).isEqualTo(10L);
        });
    }

    @Test
    void tolerance_allows_a_rounding_difference() {
        assertThat(evaluate(rule, TestSnapshots.match().event("APPROVED").tolerance("0.01")
                .payment(1, "100.0100", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0100", "CONFIRMED").build())).isEmpty();
    }
}
