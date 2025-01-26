package com.openreconcile.matching;

import static com.openreconcile.matching.TestInvoices.invoice;
import static com.openreconcile.matching.TestInvoices.invoices;
import static com.openreconcile.matching.TestInvoices.payment;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MatchClassifierTest {
    private static MatchClassifier classifier(String tolerance) {
        BigDecimal t = new BigDecimal(tolerance);
        return new MatchClassifier(() -> t);
    }

    @Test
    void one_payment_equals_one_invoice_is_exact() {
        MatchResult r = classifier("0.00").classify(payment("1180.00"), List.of(invoice("1180.00")));
        assertThat(r.matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(r.difference()).isEqualByComparingTo("0");
    }

    @Test
    void payment_larger_than_invoice_is_overpayment_with_excess() {
        MatchResult r = classifier("0.00").classify(payment("1250.50"), List.of(invoice("1180.00")));
        assertThat(r.matchCase()).isEqualTo(MatchCase.OVERPAYMENT);
        assertThat(r.difference()).isEqualByComparingTo("70.50");
    }

    @Test
    void payment_smaller_is_underpayment_with_shortfall() {
        MatchResult r = classifier("0.00").classify(payment("1000.00"), List.of(invoice("1180.00")));
        assertThat(r.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(r.difference()).isEqualByComparingTo("-180.00");
    }

    @Test
    void payment_equals_sum_of_three_invoices_is_split() {
        MatchResult r = classifier("0.00").classify(payment("600.00"), invoices("100.00", "200.50", "299.50"));
        assertThat(r.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(r.difference()).isEqualByComparingTo("0");
    }

    @Test
    void several_invoices_with_a_non_zero_difference_are_still_a_split() {
        MatchResult over = classifier("0.00").classify(payment("500.00"), invoices("300.00", "300.00"));
        assertThat(over.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(over.difference()).isEqualByComparingTo("-100.00");
        MatchResult under = classifier("0.00").classify(payment("700.00"), invoices("300.00", "300.00"));
        assertThat(under.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(under.difference()).isEqualByComparingTo("100.00");
    }

    @Test
    void no_invoices_is_unmatched() {
        MatchResult r = classifier("0.00").classify(payment("10.00"), List.of());
        assertThat(r.matchCase()).isEqualTo(MatchCase.UNMATCHED);
        assertThat(r.difference()).isEqualByComparingTo("10.00");
    }

    @Test
    void a_single_classify_never_returns_multi_payment() {
        for (String amount : List.of("50.00", "100.00", "150.00")) {
            assertThat(classifier("0.00").classify(payment(amount), List.of(invoice("100.00"))).matchCase())
                    .isNotEqualTo(MatchCase.MULTI_PAYMENT);
        }
    }

    @Test
    void difference_exactly_the_tolerance_is_exact_and_one_minor_unit_more_is_not() {
        MatchClassifier c = classifier("0.05");
        assertThat(c.classify(payment("100.05"), List.of(invoice("100.00"))).matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(c.classify(payment("99.95"), List.of(invoice("100.00"))).matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(c.classify(payment("100.0501"), List.of(invoice("100.00"))).matchCase())
                .isEqualTo(MatchCase.OVERPAYMENT);
        assertThat(c.classify(payment("99.9499"), List.of(invoice("100.00"))).matchCase())
                .isEqualTo(MatchCase.UNDERPAYMENT);
        // The same boundary for a split: three invoices, total 300.00.
        assertThat(c.classify(payment("300.05"), invoices("100.00", "100.00", "100.00")).matchCase())
                .isEqualTo(MatchCase.SPLIT);
    }

    @Test
    void the_difference_keeps_every_digit_with_four_decimals_and_two_decimal_currencies() {
        MatchResult four = classifier("0.00").classify(payment("0.3000"),
                invoices("0.1000", "0.2000", "0.0001"));
        assertThat(four.difference()).isEqualByComparingTo("-0.0001");
        MatchResult inr = classifier("0.00").classify(payment("30.21"), invoices("10.07", "20.14"));
        assertThat(inr.difference()).isEqualByComparingTo("0");
        // 0.1 + 0.2 style values that a double gets wrong.
        MatchResult exact = classifier("0.00").classify(payment("0.30"), invoices("0.10", "0.20"));
        assertThat(exact.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(exact.difference().signum()).isZero();
        assertThat(exact.difference().scale()).isEqualTo(MinorUnits.SCALE);
    }

    @Test
    void invoices_without_money_left_are_not_counted() {
        MatchResult r = classifier("0.00").classify(payment("100.00"), invoices("100.00", "0.00"));
        assertThat(r.matchCase()).isEqualTo(MatchCase.EXACT);
    }
}
