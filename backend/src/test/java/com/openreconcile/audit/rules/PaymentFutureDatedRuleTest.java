package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaymentFutureDatedRuleTest {
    private final PaymentFutureDatedRule rule = new PaymentFutureDatedRule();

    @Test
    void past_payment_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void future_payment_is_a_warning() {
        List<FindingDraft> out = evaluate(rule, LocalDate.of(2025, 1, 10), TestSnapshots.match().event("APPROVED")
                .payment(1, "100.0000", "USD", "2025-01-15", "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void payment_on_the_audit_date_is_clean() {
        assertThat(evaluate(rule, LocalDate.of(2025, 1, 15), cleanApproved())).isEmpty();
    }
}
