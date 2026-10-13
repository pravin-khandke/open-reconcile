package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class SplitTooManyInvoicesRuleTest {
    private final SplitTooManyInvoicesRule rule = new SplitTooManyInvoicesRule();

    @Test
    void two_invoices_with_max_two_is_clean() {
        assertThat(evaluate(rule, TestSnapshots.match().event("APPROVED").maxSplit(2)
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "50.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .invoice(11, "INV-2", "Acme Traders", "50.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "50.0000", "CONFIRMED").allocation(1, 11, "50.0000", "CONFIRMED").build())).isEmpty();
    }

    @Test
    void three_invoices_with_max_two_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED").maxSplit(2)
                .payment(1, "90.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "30.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .invoice(11, "INV-2", "Acme Traders", "30.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .invoice(12, "INV-3", "Acme Traders", "30.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "30.0000", "CONFIRMED").allocation(1, 11, "30.0000", "CONFIRMED")
                .allocation(1, 12, "30.0000", "CONFIRMED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void single_invoice_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }
}
