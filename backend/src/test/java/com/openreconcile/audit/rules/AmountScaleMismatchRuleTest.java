package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class AmountScaleMismatchRuleTest {
    private final AmountScaleMismatchRule rule = new AmountScaleMismatchRule();

    private List<FindingDraft> paymentAndAllocation(String payment, String allocated) {
        return evaluate(rule, TestSnapshots.match().event("APPROVED")
                .payment(1, payment, "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, allocated, "CONFIRMED").build());
    }

    @Test
    void equal_amounts_are_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void payment_ten_times_the_allocation_is_critical() {
        List<FindingDraft> out = paymentAndAllocation("1000.0000", "100.0000");
        assertThat(out).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
            assertThat(f.ruleCode()).isEqualTo("AMOUNT_SCALE_MISMATCH");
        });
    }

    @Test
    void payment_with_a_missing_digit_is_critical() {
        assertThat(paymentAndAllocation("10.0000", "100.0000")).hasSize(1);
    }

    @Test
    void ratio_of_three_is_not_a_scale_slip() {
        assertThat(paymentAndAllocation("300.0000", "100.0000")).isEmpty();
    }
}
