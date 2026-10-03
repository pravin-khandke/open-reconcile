package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class PayerNameMismatchRuleTest {
    private final PayerNameMismatchRule rule = new PayerNameMismatchRule();

    @Test
    void matching_customer_name_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void unrelated_payer_name_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Robert Smith")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.WARNING);
            assertThat(f.paymentId()).isEqualTo(1L);
        });
    }

    @Test
    void missing_payer_is_not_flagged() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", null)
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).isEmpty();
    }

    @Test
    void minor_typo_or_extra_suffix_stays_clean() {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "ACME TRADING CO")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).isEmpty();
    }
}
