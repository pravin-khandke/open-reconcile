package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Payment;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CandidateFinderTest extends MatchingTestBase {
    @Autowired CandidateFinder finder;

    private static List<Long> ids(List<ScoredInvoice> l) {
        return l.stream().map(s -> s.invoice().getId()).toList();
    }

    @Test
    void no_candidates_returns_empty_list() {
        assertThat(finder.invoicesFor(payment("100", "USD", "Nobody", "nothing"))).isEmpty();
        customer("Acme Traders");
        assertThat(finder.invoicesFor(payment("100", "USD", "Nobody", "nothing"))).isEmpty();
    }

    @Test
    void fully_paid_invoice_never_returned() {
        long c = customer("Acme Traders");
        invoice(c, "INV-1001", "100", "USD", PAY_DATE.minusDays(20), PAY_DATE.plusDays(5), "0");
        Payment p = payment("100", "USD", "Acme Traders", "Payment INV-1001");
        p.setUtr("INV1001");
        assertThat(finder.invoicesFor(p)).isEmpty();
    }

    @Test
    void partially_paid_invoice_is_returned() {
        long c = customer("Acme Traders");
        long id = invoice(c, "INV-1001", "100", "USD", PAY_DATE.minusDays(20), PAY_DATE.plusDays(5), "40");
        assertThat(ids(finder.invoicesFor(payment("40", "USD", "Acme Traders", null)))).containsExactly(id);
    }

    @Test
    void exact_utr_in_narration_wins_over_fuzzy() {
        long c = customer("Acme Traders");
        long fuzzy = invoice(c, "INV-1", "100", "USD");
        long other = customer("Elsewhere Holdings");
        long keyed = invoice(other, "UTR-998877", "5000", "USD");
        Payment p = payment("100", "USD", "Acme Traders", "NEFT UTR-998877 settlement");
        p.setUtr("UTR998877");
        List<ScoredInvoice> out = finder.invoicesFor(p);
        assertThat(ids(out)).containsExactly(keyed, fuzzy);
        assertThat(out.get(0).reasons()).contains(MatchReason.UTR, MatchReason.INVOICE_NO_IN_NARRATION);
        assertThat(out.get(0).score()).isGreaterThan(out.get(1).score());
    }

    @Test
    void cheque_number_matches_invoice_reference() {
        long c = customer("Acme Traders");
        long id = invoice(c, "CHQ-000456", "100", "USD");
        Payment p = payment("100", "USD", null, null);
        p.setChequeNo("000456");
        Payment q = payment("100", "USD", null, null);
        q.setChequeNo("CHQ000456");
        assertThat(finder.invoicesFor(p)).isEmpty();
        List<ScoredInvoice> out = finder.invoicesFor(q);
        assertThat(ids(out)).containsExactly(id);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.CHEQUE_NO);
    }

    @Test
    void invoice_number_in_narration_ignores_case_and_separators() {
        long c = customer("Acme Traders");
        long id = invoice(c, "INV/2024/001", "100", "USD");
        for (String narration : List.of("pay inv-2024-001 thanks", "INV 2024 001", "ref:inv2024001.")) {
            List<ScoredInvoice> out = finder.invoicesFor(payment("1", "USD", null, narration));
            assertThat(ids(out)).as(narration).contains(id);
        }
    }

    @Test
    void short_tokens_are_not_treated_as_invoice_numbers() {
        long c = customer("Acme Traders");
        invoice(c, "A1", "100", "USD");
        assertThat(finder.invoicesFor(payment("100", "USD", null, "A1 paid"))).isEmpty();
    }

    @Test
    void typo_in_invoice_number_found_by_levenshtein() {
        long c = customer("Acme Traders");
        long id = invoice(c, "INV-20241001", "100", "USD");
        List<ScoredInvoice> out = finder.invoicesFor(payment("100", "USD", null, "Paid INV-2024100 today"));
        assertThat(ids(out)).containsExactly(id);
        assertThat(out.get(0).reasons()).contains(MatchReason.LEVENSHTEIN_INVOICE_NO);
    }

    @Test
    void levenshtein_does_not_match_distant_numbers() {
        long c = customer("Acme Traders");
        invoice(c, "INV-20241001", "100", "USD");
        assertThat(finder.invoicesFor(payment("100", "USD", null, "Paid INV-2025999 today"))).isEmpty();
    }

    @Test
    void wrong_currency_invoice_not_returned() {
        long c = customer("Acme Traders");
        invoice(c, "INV-1001", "100", "INR");
        Payment p = payment("100", "USD", "Acme Traders", "INV-1001");
        p.setUtr("INV1001");
        assertThat(finder.invoicesFor(p)).isEmpty();
    }

    @Test
    void non_proposable_payment_gets_empty_list() {
        long c = customer("Acme Traders");
        invoice(c, "INV-1001", "100", "USD");
        Payment ret = payment("100", "USD", "Acme Traders", "INV-1001");
        ret.setProposable(false);
        assertThat(finder.invoicesFor(ret)).isEmpty();
        Payment manual = payment("100", "USD", "Acme Traders", "INV-1001");
        manual.setNeedsManualEntry(true);
        assertThat(finder.invoicesFor(manual)).isEmpty();
        Payment returned = payment("100", "USD", "Acme Traders", "INV-1001");
        returned.setReturnEntry(true);
        assertThat(finder.invoicesFor(returned)).isEmpty();
    }

    @Test
    void trigram_stage_finds_company_with_different_suffix_wording() {
        long c = customer("Acme Traders Pvt Ltd");
        long id = invoice(c, "INV-1", "250", "INR");
        customer("Zenith Machinery Pvt Ltd");
        List<ScoredInvoice> out = finder.invoicesFor(payment("250", "INR", "ACME TRADERS PRIVATE LIMITED", null));
        assertThat(ids(out)).containsExactly(id);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.TRIGRAM_NAME);
    }

    @Test
    void indian_name_variants_are_found() {
        long c = customer("Rajesh Kumar Sharma");
        long id = invoice(c, "INV-7", "5000", "INR");
        assertThat(ids(finder.invoicesFor(payment("5000", "INR", "SHARMA RAJESH KUMAR", null)))).containsExactly(id);
        long m = customer("Mohammed Iqbal Traders");
        long mi = invoice(m, "INV-8", "700", "INR");
        assertThat(ids(finder.invoicesFor(payment("700", "INR", "MOHD IQBAL TRADERS", null)))).contains(mi);
    }

    @Test
    void customer_filter_restricts_fuzzy_stages() {
        long a = customer("Acme Traders");
        long b = customer("Acme Trading Co");
        long ia = invoice(a, "INV-1", "100", "USD");
        long ib = invoice(b, "INV-2", "100", "USD");
        Payment p = payment("100", "USD", "Acme Traders", null);
        assertThat(ids(finder.invoicesFor(p))).containsExactlyInAnyOrder(ia, ib);
        assertThat(ids(finder.invoicesFor(p, b))).containsExactly(ib);
    }

    @Test
    void date_window_excludes_old_invoice_from_fuzzy_stages_but_not_exact_keys() {
        long c = customer("Acme Traders");
        long old = invoice(c, "INV-OLD1", "100", "USD", PAY_DATE.minusDays(300), PAY_DATE.minusDays(270), "100");
        long fresh = invoice(c, "INV-NEW1", "100", "USD");
        assertThat(ids(finder.invoicesFor(payment("100", "USD", "Acme Traders", null)))).containsExactly(fresh);
        assertThat(ids(finder.invoicesFor(payment("100", "USD", "Acme Traders", "inv-old1"))))
                .contains(old, fresh);
    }

    @Test
    void results_are_deduplicated_sorted_and_carry_every_reason() {
        long c = customer("Acme Traders");
        long hit = invoice(c, "INV-5001", "100", "USD");
        long weak = invoice(c, "INV-9", "9000", "USD");
        Payment p = payment("100", "USD", "Acme Traders", "pay INV-5001 and INV-5001");
        p.setUtr("INV5001");
        List<ScoredInvoice> out = finder.invoicesFor(p);
        assertThat(ids(out)).containsExactly(hit, weak);
        assertThat(out.get(0).reasons()).containsExactly(
                MatchReason.UTR, MatchReason.INVOICE_NO_IN_NARRATION, MatchReason.TRIGRAM_NAME);
        assertThat(out).isSortedAccordingTo((x, y) -> Double.compare(y.score(), x.score()));
        assertThat(out).allSatisfy(s -> assertThat(s.score()).isBetween(0.0, 1.0));
    }

    @Test
    void result_is_capped() {
        long c = customer("Acme Traders");
        for (int i = 0; i < CandidateFinder.MAX_RESULTS + 20; i++) invoice(c, "INV-" + (100000 + i), "100", "USD");
        assertThat(finder.invoicesFor(payment("100", "USD", "Acme Traders", null)))
                .hasSize(CandidateFinder.MAX_RESULTS);
    }

    @Test
    void fulltext_stage_proposes_open_invoices_of_customer_paid_by_a_similar_narration() {
        long c = customer("Quarterly Supplies");
        long paid = invoice(c, "INV-3000", "100", "USD", PAY_DATE.minusDays(80), PAY_DATE.minusDays(50), "0");
        long open = invoice(c, "INV-3001", "100", "USD");
        long pid = jdbc.queryForObject(
                "INSERT INTO payment(source, amount, currency, date, narration, status)"
                        + " VALUES ('STATEMENT', 100, 'USD', ?, 'NEFT ramesh enterprises monthly retainer', 'APPROVED')"
                        + " RETURNING id", Long.class, PAY_DATE.minusDays(40));
        jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status) VALUES (?, ?, 100, 'APPROVED')",
                pid, paid);
        List<ScoredInvoice> out = finder.invoicesFor(payment("100", "USD", "unknown", "Ramesh Enterprises monthly retainer"));
        assertThat(ids(out)).containsExactly(open);
        assertThat(out.get(0).reasons()).containsExactly(MatchReason.FULLTEXT);
    }

    @Test
    void hostile_text_is_harmless() {
        long c = customer("O'Brien & Sons");
        invoice(c, "INV-1001", "100", "USD");
        String evil = "x'); DROP TABLE invoice; -- % _ \\ \\' \" $1 ?";
        Payment p = payment("100", "USD", evil, evil);
        p.setUtr(evil);
        p.setChequeNo("%");
        assertThat(finder.invoicesFor(p)).isNotNull();
        Payment q = payment("100", "USD", "O'Brien & Sons", "% \\ _ '");
        assertThat(finder.invoicesFor(q)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice", Integer.class)).isEqualTo(1);
    }

    @Test
    void very_long_narration_is_bounded() {
        long c = customer("Acme Traders");
        long id = invoice(c, "INV-1001", "100", "USD");
        String narration = "pay INV-1001 " + ("lorem ipsum dolor sit amet 123456 ").repeat(30_000);
        long t0 = System.nanoTime();
        List<ScoredInvoice> out = finder.invoicesFor(payment("100", "USD", "Acme Traders", narration));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(2000);
        assertThat(ids(out)).containsExactly(id);
    }

    private void paidBefore(long customerId, String narration, int daysAgo) {
        long old = invoice(customerId, "OLD-" + System.nanoTime(), "10", "USD",
                PAY_DATE.minusDays(200), PAY_DATE.minusDays(180), "0");
        long pid = jdbc.queryForObject(
                "INSERT INTO payment(source, amount, currency, date, narration, status)"
                        + " VALUES ('STATEMENT', 10, 'USD', ?, ?, 'APPROVED') RETURNING id", Long.class,
                PAY_DATE.minusDays(daysAgo), narration);
        jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status) VALUES (?, ?, 10, 'APPROVED')",
                pid, old);
    }

    @Test
    void three_digit_token_does_not_key_match_invoice_number() {
        long c = customer("Acme Traders");
        invoice(c, "100", "100", "USD");
        assertThat(finder.invoicesFor(payment("100", "USD", null, "paid 100 today"))).isEmpty();
    }

    @Test
    void generic_narration_yields_no_fulltext_candidates() {
        long c = customer("Quarterly Supplies");
        invoice(c, "INV-3001", "100", "USD");
        paidBefore(c, "NEFT payment transfer ref 12", 40);
        assertThat(CandidateFinder.fulltextTerms("NEFT Payment TRANSFER ref 12 IMPS upi cheque invoice inv 123")).isEmpty();
        assertThat(finder.invoicesFor(payment("100", "USD", null, "NEFT payment transfer ref 12"))).isEmpty();
        assertThat(CandidateFinder.fulltextTerms("ramesh 1234 retainer")).isEqualTo("ramesh 1234 retainer");
    }

    @Test
    void fulltext_stage_is_skipped_when_too_many_customers_match() {
        for (int i = 0; i < CandidateFinder.MAX_FULLTEXT_CUSTOMERS + 1; i++) {
            long c = customer("Supplier Number " + i + "x");
            invoice(c, "INV-" + (4000 + i), "100", "USD");
            paidBefore(c, "ramesh enterprises monthly retainer", 40 + i);
        }
        assertThat(finder.invoicesFor(payment("100", "USD", "unknown", "ramesh enterprises monthly retainer")))
                .isEmpty();
    }

    @Test
    void fulltext_runs_when_customers_are_within_the_limit_and_score_is_capped() {
        for (int i = 0; i < CandidateFinder.MAX_FULLTEXT_CUSTOMERS; i++) {
            long c = customer("Supplier Number " + i + "x");
            invoice(c, "INV-" + (4000 + i), "100", "USD");
            paidBefore(c, "ramesh enterprises monthly retainer", 40 + i);
        }
        List<ScoredInvoice> out = finder.invoicesFor(payment("100", "USD", "unknown", "ramesh enterprises monthly retainer"));
        assertThat(out).hasSize(CandidateFinder.MAX_FULLTEXT_CUSTOMERS);
        assertThat(out).allSatisfy(s -> {
            assertThat(s.reasons()).containsExactly(MatchReason.FULLTEXT);
            assertThat(s.score()).isLessThanOrEqualTo(Scorer.FULLTEXT_ONLY_CAP);
        });
    }

    @Test
    void customer_filter_applies_to_narration_key_stage_but_not_to_utr() {
        long a = customer("Acme Traders");
        long b = customer("Other Co");
        long ia = invoice(a, "INV-2001", "100", "USD");
        long ib = invoice(b, "INV-2002", "100", "USD");
        Payment p = payment("100", "USD", null, "INV-2001 INV-2002");
        assertThat(ids(finder.invoicesFor(p))).containsExactlyInAnyOrder(ia, ib);
        assertThat(ids(finder.invoicesFor(p, a))).containsExactly(ia);
        Payment u = payment("100", "USD", null, null);
        u.setUtr("INV2002");
        assertThat(ids(finder.invoicesFor(u, a))).containsExactly(ib);
    }
}
