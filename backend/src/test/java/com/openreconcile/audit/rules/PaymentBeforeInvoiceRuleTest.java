package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaymentBeforeInvoiceRuleTest {
    private final PaymentBeforeInvoiceRule rule = new PaymentBeforeInvoiceRule();

    private FindingDraft one(String payDate, int window) {
        List<FindingDraft> out = evaluate(rule, TestSnapshots.match().event("APPROVED").windowDays(window)
                .payment(1, "100.0000", "USD", payDate, "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-20", "2025-02-10", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
        return out.isEmpty() ? null : out.get(0);
    }

    @Test
    void payment_on_the_issue_date_is_clean() {
        assertThat(one("2025-01-20", 30)).isNull();
    }

    @Test
    void payment_shortly_before_issue_is_a_warning() {
        FindingDraft f = one("2025-01-15", 30);
        assertThat(f).isNotNull();
        assertThat(f.severity()).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void payment_far_before_issue_is_critical() {
        FindingDraft f = one("2024-12-01", 30);
        assertThat(f).isNotNull();
        assertThat(f.severity()).isEqualTo(AuditSeverity.CRITICAL);
    }

    @Test
    void normal_payment_after_issue_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }
}
