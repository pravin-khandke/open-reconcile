package com.openreconcile.audit.rules;

import static com.openreconcile.audit.TestSnapshots.cleanApproved;
import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class DateOutsideWindowRuleTest {
    private final DateOutsideWindowRule rule = new DateOutsideWindowRule();

    private List<FindingDraft> withPayDate(String payDate) {
        return evaluate(rule, TestSnapshots.match().event("APPROVED").windowDays(30)
                .payment(1, "100.0000", "USD", payDate, "Acme Traders")
                .invoice(10, "INV-1", "Acme Traders", "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(1, 10, "100.0000", "CONFIRMED").build());
    }

    @Test
    void payment_inside_the_window_is_clean() {
        assertThat(evaluate(rule, cleanApproved())).isEmpty();
    }

    @Test
    void payment_long_after_due_date_is_a_warning() {
        List<FindingDraft> out = withPayDate("2025-04-01");
        assertThat(out).singleElement().extracting(FindingDraft::severity).isEqualTo(AuditSeverity.WARNING);
    }

    @Test
    void payment_long_before_issue_date_is_a_warning() {
        assertThat(withPayDate("2024-10-01")).hasSize(1);
    }

    @Test
    void edge_of_window_is_clean() {
        assertThat(withPayDate("2025-02-19")).isEmpty();   // due + 30 days
    }
}
