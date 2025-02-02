package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ProposalEngineTest extends MatchingTestBase {
    private static final Duration BUDGET = Duration.ofSeconds(5);
    private static final String CUSTOMER = "Acme Traders Pvt Ltd";
    private static final String PAYER = "Acme Traders";

    @Autowired ProposalEngine engine;
    @Autowired PaymentRepository payments;
    @Autowired SettingsService settings;

    @AfterEach
    void restore() {
        settings.apply(java.util.Map.of(SettingKey.AMOUNT_TOLERANCE.name(), SettingKey.AMOUNT_TOLERANCE.defaultValue(),
                SettingKey.MAX_SPLIT_INVOICES.name(), SettingKey.MAX_SPLIT_INVOICES.defaultValue()), "test");
    }

    private Payment pay(String amount) {
        return payments.save(payment(amount, "INR", PAYER, "NEFT payment"));
    }

    private static BigDecimal allocated(MatchProposal m) {
        return m.allocations().stream().map(MatchProposal.ProposedAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void one_payment_equals_one_invoice_is_exact() {
        long c = customer(CUSTOMER);
        long inv = invoice(c, "INV-1001", "1180.00", "INR");
        Payment p = pay("1180.00");
        MatchProposal m = engine.propose(p, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(m.allocations()).extracting(MatchProposal.ProposedAllocation::invoiceId).containsExactly(inv);
        assertThat(m.confidence()).isLessThan(0.90);   // name and amount only: never above medium
        assertThat(m.confidence()).isGreaterThan(0.0);
    }

    @Test
    void a_utr_hit_with_the_exact_amount_reaches_high_confidence() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1180.00", "INR");
        Payment p = payment("1180.00", "INR", PAYER, "NEFT");
        p.setUtr("INV-1001");
        p = payments.save(p);
        MatchProposal m = engine.propose(p, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(m.confidence()).isGreaterThanOrEqualTo(0.90);
    }

    @Test
    void payment_larger_than_invoice_is_overpayment_with_excess() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1180.00", "INR");
        MatchProposal m = engine.propose(pay("1250.00"), BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.OVERPAYMENT);
        assertThat(m.difference()).isEqualByComparingTo("70.00");
        assertThat(allocated(m)).isEqualByComparingTo("1180.00");
    }

    @Test
    void payment_smaller_is_underpayment_with_shortfall() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1180.00", "INR");
        MatchProposal m = engine.propose(pay("1000.00"), BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(m.difference()).isEqualByComparingTo("-180.00");
        assertThat(allocated(m)).isEqualByComparingTo("1000.00");
    }

    @Test
    void payment_equals_sum_of_three_invoices_is_split() {
        long c = customer(CUSTOMER);
        long a = invoice(c, "INV-1", "100.00", "INR");
        long b = invoice(c, "INV-2", "200.50", "INR");
        long d = invoice(c, "INV-3", "299.50", "INR");
        invoice(c, "INV-4", "777.00", "INR");
        MatchProposal m = engine.propose(pay("600.00"), BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(m.allocations()).extracting(MatchProposal.ProposedAllocation::invoiceId).containsExactlyInAnyOrder(a, b, d);
        assertThat(m.difference()).isEqualByComparingTo("0");
        assertThat(m.warning()).isFalse();
        assertThat(allocated(m)).isEqualByComparingTo("600.00");
    }

    @Test
    void a_split_is_limited_by_max_split_invoices() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "200.50", "INR");
        invoice(c, "INV-3", "299.50", "INR");
        settings.set(SettingKey.MAX_SPLIT_INVOICES, "2", "test");
        MatchProposal m = engine.propose(pay("600.00"), BUDGET).orElseThrow();
        assertThat(m.matchCase()).isNotEqualTo(MatchCase.SPLIT);
    }

    @Test
    void a_split_never_mixes_customers() {
        long acme = customer(CUSTOMER);
        long other = customer("Acme Traders Limited Partnership");
        invoice(acme, "INV-1", "100.00", "INR");
        invoice(other, "INV-2", "200.00", "INR");
        MatchProposal m = engine.propose(pay("300.00"), BUDGET).orElseThrow();
        assertThat(m.matchCase()).isNotEqualTo(MatchCase.SPLIT);
    }

    @Test
    void two_payments_sum_to_one_invoice_is_multi_payment() {
        long c = customer(CUSTOMER);
        long inv = invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment b = pay("600.00");
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.MULTI_PAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId(), b.getId());
        assertThat(m.allocations()).extracting(MatchProposal.ProposedAllocation::invoiceId).containsOnly(inv);
        assertThat(allocated(m)).isEqualByComparingTo("1000.00");
        assertThat(m.difference()).isEqualByComparingTo("0");
        assertThat(m.confidence()).isLessThan(0.90);
    }

    @Test
    void multi_payment_ignores_payments_that_are_not_new_other_payers_other_currencies_and_far_dates() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment inProposal = pay("600.00");
        jdbc.update("UPDATE payment SET status = 'PROPOSED' WHERE id = ?", inProposal.getId());
        payments.save(payment("600.00", "INR", "Zenith Works Corp", "NEFT"));
        payments.save(payment("600.00", "USD", PAYER, "NEFT"));
        Payment far = payment("600.00", "INR", PAYER, "NEFT");
        far = payments.save(far);
        jdbc.update("UPDATE payment SET date = ? WHERE id = ?", PAY_DATE.minusDays(200), far.getId());
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId());
    }

    @Test
    void a_payment_already_in_a_multi_payment_proposal_is_not_reused_by_another() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment b = pay("600.00");
        Payment third = pay("600.00");
        MatchProposal first = engine.propose(a, BUDGET).orElseThrow();
        assertThat(first.paymentIds()).containsExactly(a.getId(), b.getId());   // earliest id wins the tie
        jdbc.update("UPDATE payment SET status = 'PROPOSED' WHERE id IN (?, ?)", a.getId(), b.getId());
        // The third now sees no NEW partner: it stays a plain underpayment.
        Payment reloaded = payments.findById(third.getId()).orElseThrow();
        MatchProposal m = engine.propose(reloaded, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(m.paymentIds()).containsExactly(third.getId());
    }

    @Test
    void nothing_plausible_gives_no_proposal() {
        long c = customer("Totally Different Company");
        invoice(c, "INV-9", "5000.00", "INR");
        assertThat(engine.propose(pay("12.34"), BUDGET)).isEmpty();
    }

    @Test
    void payments_that_are_not_new_or_not_proposable_get_no_proposal() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1180.00", "INR");
        Payment p = pay("1180.00");
        jdbc.update("UPDATE payment SET status = 'APPROVED' WHERE id = ?", p.getId());
        assertThat(engine.propose(payments.findById(p.getId()).orElseThrow(), BUDGET)).isEmpty();
        Payment q = pay("1180.00");
        jdbc.update("UPDATE payment SET proposable = false WHERE id = ?", q.getId());
        assertThat(engine.propose(payments.findById(q.getId()).orElseThrow(), BUDGET)).isEmpty();
    }

    @Test
    void tolerance_boundary_decides_between_exact_and_overpayment() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "100.00", "INR");
        settings.set(SettingKey.AMOUNT_TOLERANCE, "0.05", "test");
        assertThat(engine.propose(pay("100.05"), BUDGET).orElseThrow().matchCase()).isEqualTo(MatchCase.EXACT);
        assertThat(engine.propose(pay("100.06"), BUDGET).orElseThrow().matchCase()).isEqualTo(MatchCase.OVERPAYMENT);
    }

    @Test
    void identical_amounts_give_a_stable_choice() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "250.00", "INR");
        invoice(c, "INV-2", "250.00", "INR");
        Payment p = pay("250.00");
        Optional<MatchProposal> first = engine.propose(p, BUDGET);
        for (int i = 0; i < 5; i++) assertThat(engine.propose(p, BUDGET)).isEqualTo(first);
    }

    @Test
    void four_decimal_amounts_are_split_without_rounding_loss() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "0.1000", "INR");
        invoice(c, "INV-2", "0.2000", "INR");
        invoice(c, "INV-3", "0.3333", "INR");
        // Add a currency amount that doubles would round.
        Payment p = pay("0.6333");
        MatchProposal m = engine.propose(p, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(allocated(m)).isEqualByComparingTo("0.6333");
        assertThat(m.difference()).isEqualByComparingTo("0");
        assertThat(List.of(m.allocations().size())).containsExactly(3);
    }

    @Test
    void a_utr_backed_underpayment_survives_a_weaker_multi_payment() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = payment("400.00", "INR", PAYER, "NEFT");
        a.setUtr("INV-1001");
        a = payments.save(a);
        pay("600.00");
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.UNDERPAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId());
        assertThat(m.confidence()).isGreaterThanOrEqualTo(0.75);
    }

    @Test
    void a_partner_with_its_own_key_backed_exact_match_is_not_taken() {
        long c = customer(CUSTOMER);
        long other = customer("Zenith Works Corp");
        invoice(c, "INV-1001", "1000.00", "INR");
        invoice(other, "INV-2002", "600.00", "INR");
        Payment a = pay("400.00");
        Payment b = payment("600.00", "INR", PAYER, "NEFT");
        b.setUtr("INV-2002");
        b = payments.save(b);
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.paymentIds()).doesNotContain(b.getId());
        assertThat(m.matchCase()).isNotEqualTo(MatchCase.MULTI_PAYMENT);
    }

    @Test
    void a_partner_with_its_own_exact_amount_match_is_not_taken() {
        long c = customer(CUSTOMER);
        long other = customer(PAYER + " Exports Division");
        invoice(c, "INV-1001", "1000.00", "INR");
        invoice(other, "INV-3003", "600.00", "INR");
        Payment a = pay("400.00");
        Payment b = pay("600.00");
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.paymentIds()).doesNotContain(b.getId());
    }

    @Test
    void a_genuinely_better_multi_payment_still_wins() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment b = pay("600.00");
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.MULTI_PAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId(), b.getId());
    }

    @Test
    void a_blank_payer_never_identifies_the_customer_for_a_multi_payment() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        payments.save(payment("600.00", "INR", null, "NEFT"));
        MatchProposal withBlankPartner = engine.propose(a, BUDGET).orElseThrow();
        assertThat(withBlankPartner.matchCase()).isNotEqualTo(MatchCase.MULTI_PAYMENT);

        jdbc.update("DELETE FROM payment");
        Payment blank = payments.save(payment("400.00", "INR", " ", "NEFT"));
        payments.save(payment("600.00", "INR", PAYER, "NEFT"));
        MatchProposal withBlankAnchor = engine.propose(blank, BUDGET).orElse(null);
        assertThat(withBlankAnchor == null || withBlankAnchor.matchCase() != MatchCase.MULTI_PAYMENT).isTrue();
    }

    @Test
    void the_partner_fetch_prefers_payments_close_to_the_payment_date() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1001", "1000.00", "INR");
        Payment a = pay("400.00");
        Payment partner = pay("600.00");
        // More decoys than the fetch size, all dated earlier than the partner and too big to help.
        java.util.List<Object[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < ProposalEngine.PARTNER_FETCH + 10; i++) {
            rows.add(new Object[] {PAY_DATE.minusDays(29)});
        }
        jdbc.batchUpdate("INSERT INTO payment(source, amount, currency, date, payer, narration, status)"
                + " VALUES ('STATEMENT', 5000.00, 'INR', ?, 'Acme Traders', 'NEFT', 'NEW')", rows, 100,
                (ps, r) -> ps.setObject(1, r[0]));
        MatchProposal m = engine.propose(a, BUDGET).orElseThrow();
        assertThat(m.matchCase()).isEqualTo(MatchCase.MULTI_PAYMENT);
        assertThat(m.paymentIds()).containsExactly(a.getId(), partner.getId());
    }

    @Test
    void a_timed_out_split_search_is_noted_in_the_evidence() {
        long c = customer(CUSTOMER);
        invoice(c, "INV-1", "100.00", "INR");
        invoice(c, "INV-2", "200.50", "INR");
        invoice(c, "INV-3", "299.50", "INR");
        MatchProposal m = engine.propose(pay("600.00"), Duration.ZERO).orElseThrow();
        assertThat(m.matchCase()).isNotEqualTo(MatchCase.SPLIT);
        assertThat(m.evidence()).anyMatch(e -> e.contains("time limit"));
        MatchProposal ok = engine.propose(payments.findById(pay("600.00").getId()).orElseThrow(), BUDGET).orElseThrow();
        assertThat(ok.matchCase()).isEqualTo(MatchCase.SPLIT);
        assertThat(ok.evidence()).noneMatch(e -> e.contains("time limit"));
    }
}
