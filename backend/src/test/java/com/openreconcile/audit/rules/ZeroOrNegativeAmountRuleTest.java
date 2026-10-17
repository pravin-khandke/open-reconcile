package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class ZeroOrNegativeAmountRuleTest {
    private final ZeroOrNegativeAmountRule rule = new ZeroOrNegativeAmountRule();

    @Test
    void positive_amounts_are_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void zero_payment_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "0", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "0", "CONFIRMED").build());
        assertThat(out).extracting(FindingDraft::severity).containsOnly(AuditSeverity.CRITICAL);
        assertThat(out).anySatisfy(f -> assertThat(f.discriminator()).isEqualTo("payment:1"));
    }

    @Test
    void negative_allocation_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "-5.0000", "CONFIRMED").build());
        assertThat(out).anySatisfy(f -> assertThat(f.discriminator()).isEqualTo("allocation:1:10"));
    }

    @Test
    void zero_invoice_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("PROPOSED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "0", "USD", "2025-01-01", "2025-01-20", "0")
                .allocation(1, 10, "0", "PROPOSED").build());
        assertThat(out).anySatisfy(f -> assertThat(f.discriminator()).isEqualTo("invoice:10"));
    }
}
