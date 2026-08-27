package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import org.junit.jupiter.api.Test;

class DuplicateInvoiceNumberRuleTest {
    private final DuplicateInvoiceNumberRule rule = new DuplicateInvoiceNumberRule();

    private static MatchSnapshot match(long historyId, long proposalId, long paymentId, long invoiceId,
                                       String number, String customer) {
        return TestSnapshots.match().historyId(historyId).proposalId(proposalId)
                .payment(paymentId, "100.0000", "USD", "2025-01-15", customer)
                .invoice(invoiceId, number, customer, "100.0000", "USD", "2025-01-01", "2025-01-20", "0.0000")
                .allocation(paymentId, invoiceId, "100.0000", "CONFIRMED").build();
    }

    @Test
    void same_invoice_number_on_two_invoice_ids_is_ambiguous() {
        List<FindingDraft> out = evaluate(rule, match(1, 1, 1, 10, "INV-1042", "Acme Traders"),
                match(2, 2, 2, 20, "inv-1042", "Beta Corp"));
        assertThat(out).hasSize(2);
        assertThat(out).allSatisfy(f -> assertThat(f.severity()).isEqualTo(AuditSeverity.WARNING));
    }

    @Test
    void same_invoice_id_repeated_is_clean() {
        assertThat(evaluate(rule, match(1, 1, 1, 10, "INV-1", "Acme Traders"),
                match(2, 2, 2, 10, "INV-1", "Acme Traders"))).isEmpty();
    }

    @Test
    void different_invoice_numbers_are_clean() {
        assertThat(evaluate(rule, match(1, 1, 1, 10, "INV-1", "Acme Traders"),
                match(2, 2, 2, 20, "INV-2", "Acme Traders"))).isEmpty();
    }
}
