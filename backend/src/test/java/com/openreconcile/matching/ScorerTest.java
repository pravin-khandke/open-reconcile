package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ScorerTest {
    private static final LocalDate D = LocalDate.of(2024, 12, 1);
    private final Scorer scorer = new Scorer(null);

    private static Payment pay(String payer, String amount) {
        Payment p = new Payment(PaymentSource.STATEMENT, new BigDecimal(amount), "USD", D);
        p.setPayer(payer);
        return p;
    }

    private static Invoice inv(String number, String amount) {
        return new Invoice(1L, number, new BigDecimal(amount), "USD", D.minusDays(20), D.plusDays(5));
    }

    @Test
    void reordered_name_scores_high() {
        assertThat(Scorer.nameSimilarity("Scott Smith", "Smith Scott")).isGreaterThan(0.95);
        assertThat(Scorer.nameSimilarity("Smith, Scott", "Scott Smith")).isGreaterThan(0.95);
        double reordered = scorer.score(pay("Smith Scott", "100"), inv("A-1", "100"), "Scott Smith");
        double unrelated = scorer.score(pay("Zed Quux", "100"), inv("A-1", "100"), "Scott Smith");
        assertThat(reordered).isGreaterThan(unrelated + 0.2);
    }

    @Test
    void company_suffixes_and_case_are_ignored() {
        assertThat(Scorer.nameSimilarity("ACME TRADERS PRIVATE LIMITED", "Acme Traders Pvt Ltd")).isEqualTo(1.0);
        assertThat(Scorer.nameSimilarity("Globex Corp.", "GLOBEX INC")).isEqualTo(1.0);
    }

    @Test
    void indian_name_variants_score_high() {
        assertThat(Scorer.nameSimilarity("SHARMA RAJESH KUMAR", "Rajesh Kumar Sharma")).isGreaterThan(0.95);
        assertThat(Scorer.nameSimilarity("Mohd Iqbal", "Mohammed Iqbal")).isGreaterThan(0.85);
        assertThat(Scorer.nameSimilarity("श्रीनिवासन अय्यर", "अय्यर श्रीनिवासन")).isGreaterThan(0.95);
        assertThat(Scorer.nameSimilarity("José Ñandú", "Jose Nandu")).isGreaterThan(0.7);
    }

    @Test
    void amount_closeness_orders_exact_then_within_one_percent_then_far() {
        double exact = Scorer.amountCloseness(new BigDecimal("100.00"), new BigDecimal("100.00"));
        double near = Scorer.amountCloseness(new BigDecimal("100.50"), new BigDecimal("100.00"));
        double off = Scorer.amountCloseness(new BigDecimal("110.00"), new BigDecimal("100.00"));
        double over = Scorer.amountCloseness(new BigDecimal("1000000"), new BigDecimal("100.00"));
        assertThat(exact).isEqualTo(1.0);
        assertThat(near).isBetween(0.9, 1.0);
        assertThat(off).isLessThan(near).isGreaterThan(0.0);
        assertThat(over).isBetween(0.0, off);
        assertThat(Scorer.amountCloseness(new BigDecimal("5"), BigDecimal.ZERO)).isZero();
        assertThat(Scorer.amountCloseness(new BigDecimal("-5"), new BigDecimal("5"))).isZero();
    }

    @Test
    void overpayment_is_scored_by_closeness_not_rejected() {
        assertThat(scorer.score(pay("Acme", "105"), inv("A-1", "100"), "Acme")).isGreaterThan(0.0);
    }

    @Test
    void exact_key_hit_beats_best_possible_fuzzy_candidate() {
        Payment p = pay("Acme", "100");
        p.setUtr("UTR-998877");
        double fuzzyBest = scorer.score(p, inv("A-1", "100"), "Acme");
        double utr = scorer.score(p, inv("UTR998877", "5000"), "Somebody Else");
        assertThat(utr).isGreaterThan(fuzzyBest);

        Payment c = pay("Acme", "100");
        c.setChequeNo("000456");
        assertThat(scorer.score(c, inv("000456", "1"), "Nobody")).isGreaterThan(fuzzyBest);

        Payment n = pay("Acme", "100");
        n.setNarration("Payment against INV/2024/001 thanks");
        assertThat(scorer.score(n, inv("INV-2024-001", "1"), "Nobody")).isGreaterThan(fuzzyBest);
    }

    @Test
    void score_is_always_between_zero_and_one() {
        Payment p = pay(null, "0");
        assertThat(scorer.score(p, inv("A", "0"), null)).isBetween(0.0, 1.0);
        Payment q = pay("x", "1");
        q.setUtr("A-1");
        assertThat(scorer.score(q, inv("A1", "1"), "x")).isBetween(0.0, 1.0);
    }

    @Test
    void narration_hit_needs_corroboration_to_reach_high_confidence() {
        Payment n = pay("Zed Quux", "9999");
        n.setNarration("pay INV-2024-001 thanks");
        Invoice i = inv("INV-2024-001", "100");
        double uncorroborated = scorer.score(n, i, "Acme Traders");
        assertThat(uncorroborated).isLessThan(0.90).isGreaterThan(Scorer.FUZZY_CAP);

        Payment byName = pay("Acme Traders", "9999");
        byName.setNarration("pay INV-2024-001 thanks");
        assertThat(scorer.score(byName, i, "Acme Traders")).isGreaterThanOrEqualTo(0.90);

        Payment byAmount = pay("Zed Quux", "100");
        byAmount.setNarration("pay INV-2024-001 thanks");
        assertThat(scorer.score(byAmount, i, "Acme Traders")).isGreaterThanOrEqualTo(0.90);
    }

    @Test
    void short_or_digitless_narration_words_are_not_keys() {
        Payment p = pay("Acme", "100");
        p.setNarration("paid 100 and 2024 and abcd");
        assertThat(MatchText.referenceCandidates(p.getNarration())).doesNotContain("100", "abcd");
        // joined runs of words need 6 characters or more
        assertThat(MatchText.referenceCandidates("inv 12")).doesNotContain("inv12");
        assertThat(MatchText.referenceCandidates("inv 1234")).contains("inv1234");
    }

    @Test
    void fulltext_only_candidates_are_capped() {
        Payment p = pay("Acme", "100");
        Invoice i = inv("A-1", "100");
        double plain = scorer.score(p, i, "Acme");
        double capped = scorer.score(p, i, "Acme", MatchText.referenceCandidates(null),
                java.util.List.of(MatchReason.FULLTEXT));
        assertThat(plain).isGreaterThan(Scorer.FULLTEXT_ONLY_CAP);
        assertThat(capped).isEqualTo(Scorer.FULLTEXT_ONLY_CAP);
        double mixed = scorer.score(p, i, "Acme", MatchText.referenceCandidates(null),
                java.util.List.of(MatchReason.FULLTEXT, MatchReason.TRIGRAM_NAME));
        assertThat(mixed).isEqualTo(plain);
    }
}
