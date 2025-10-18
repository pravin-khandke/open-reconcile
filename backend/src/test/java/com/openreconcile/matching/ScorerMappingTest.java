package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScorerMappingTest {
    private static final LocalDate D = LocalDate.of(2024, 12, 1);
    private final Scorer scorer = new Scorer(null);

    private static Payment pay(String payer, String amount) {
        Payment p = new Payment(PaymentSource.CHECK_OCR, new BigDecimal(amount), "USD", D);
        p.setPayer(payer);
        return p;
    }

    private static Invoice inv(String number, String amount) {
        return new Invoice(1L, number, new BigDecimal(amount), "USD", D.minusDays(20), D.plusDays(5));
    }

    @Test
    void mapping_beats_a_fuzzy_only_candidate_with_a_different_payer() {
        Payment p = pay("Unknown Remitter", "100.00");
        Invoice i = inv("INV-1", "100.00");
        var refs = MatchText.referenceCandidates(p.getNarration());
        double fuzzy = scorer.score(p, i, "Acme Traders", refs, List.of(MatchReason.TRIGRAM_NAME));
        double alias = scorer.score(p, i, "Acme Traders", refs, List.of(MatchReason.CUSTOMER_ALIAS));
        double micr = scorer.score(p, i, "Acme Traders", refs, List.of(MatchReason.MICR_MAPPING));
        assertThat(alias).isBetween(Scorer.MAPPING_BASE, 1.0);
        assertThat(alias).isGreaterThan(fuzzy).isGreaterThan(Scorer.FUZZY_CAP);
        assertThat(micr).isEqualTo(alias);
        assertThat(alias).isEqualTo(1.0);
    }

    @Test
    void mapping_score_falls_with_amount_distance_but_stays_above_fuzzy() {
        Payment p = pay("Unknown Remitter", "50.00");
        Invoice i = inv("INV-1", "100.00");
        double score = scorer.score(p, i, "Acme Traders", MatchText.referenceCandidates(null),
                List.of(MatchReason.CUSTOMER_ALIAS));
        assertThat(score).isBetween(Scorer.MAPPING_BASE, 1.0).isLessThan(1.0);
    }

    @Test
    void mapping_with_fulltext_is_not_capped_like_fulltext_only() {
        Payment p = pay("Unknown Remitter", "100.00");
        Invoice i = inv("INV-1", "100.00");
        double mapped = scorer.score(p, i, "Acme Traders", MatchText.referenceCandidates(null),
                List.of(MatchReason.FULLTEXT, MatchReason.CUSTOMER_ALIAS));
        assertThat(mapped).isGreaterThan(Scorer.FULLTEXT_ONLY_CAP);
    }
}
