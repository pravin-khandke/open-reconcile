package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class AmountMismatchRuleTest {
    private final AmountMismatchRule rule = new AmountMismatchRule();

    @Test
    void clean_match_has_no_finding() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void approved_overpayment_without_confirmation_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "120.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).hasSize(1);
        assertThat(out.get(0).severity()).isEqualTo(AuditSeverity.CRITICAL);
        assertThat(out.get(0).discriminator()).isEqualTo("OVER");
    }

    @Test
    void approved_overpayment_with_confirmation_is_not_flagged() {
        assertThat(evaluate(rule, TestSnapshots.match().event("APPROVED").confirmedOverpayment(true)
                .payment(1, "120.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build())).isEmpty();
    }

    @Test
    void pending_overpayment_is_only_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("PROPOSED")
                .payment(1, "120.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "100.0000")
                .allocation(1, 10, "100.0000", "PROPOSED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void allocations_above_the_payment_are_always_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "90.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "10.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).anySatisfy(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.discriminator()).isEqualTo("EXCEEDS");
        });
    }

    @Test
    void approved_underpayment_without_confirmation_is_critical() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "60.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "40.0000")
                .allocation(1, 10, "60.0000", "CONFIRMED").build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.discriminator()).isEqualTo("UNDER:10");
        });
    }

    @Test
    void approved_underpayment_with_confirmation_is_not_flagged() {
        assertThat(evaluate(rule, TestSnapshots.match().event("APPROVED").confirmedUnderpayment(true)
                .payment(1, "60.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "40.0000")
                .allocation(1, 10, "60.0000", "CONFIRMED").build())).isEmpty();
    }
}
