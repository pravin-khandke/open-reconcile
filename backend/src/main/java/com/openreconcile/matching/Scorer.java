package com.openreconcile.matching;

import com.openreconcile.domain.CustomerRepository;
import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Scores how well an invoice fits a payment, from 0 to 1.
 *
 * <p>Two tiers keep an exact reference above any guess. First a fuzzy blend in 0..1:
 * <pre>fuzzy = min(1, NAME_WEIGHT * name + AMOUNT_WEIGHT * amount + NEAR_KEY_WEIGHT * nearKey)</pre>
 * where name is Jaro-Winkler of the payer and the customer name (the better of the straight and the
 * token sorted comparison, after lower casing, dropping punctuation and company suffixes), amount is the
 * closeness of the payment to the invoice remaining, and nearKey is 1 when a narration word is within a
 * small edit distance of the invoice number.
 *
 * <p>With no exact key hit the score is {@code FUZZY_CAP * fuzzy}, so it never exceeds {@value #FUZZY_CAP}.
 * With an exact key hit the score is {@code base + (1 - base) * fuzzy}, where base is
 * {@value #UTR_CHEQUE_BASE} for a UTR or cheque number equal to the invoice number and
 * {@value #NARRATION_BASE} for the invoice number found in the narration. Both bases are above
 * {@code FUZZY_CAP}, so a key hit always wins over a fuzzy only candidate.
 *
 * <p>Amount closeness with r = |payment - remaining| / remaining: 1.0 when equal, 1 - 5r up to r = 1%
 * (so 0.95 at 1%), then 0.95 / (1 + 10 (r - 0.01)), which decays towards 0 and is never negative.
 * A payment above the remaining (an overpayment) is scored the same way.
 */
@Component
public class Scorer {
    static final double NAME_WEIGHT = 0.55;
    static final double AMOUNT_WEIGHT = 0.45;
    static final double NEAR_KEY_WEIGHT = 0.15;
    static final double FUZZY_CAP = 0.89;
    static final double UTR_CHEQUE_BASE = 0.92;
    static final double NARRATION_BASE = 0.90;
    private static final BigDecimal ONE_PERCENT = new BigDecimal("0.01");

    private final CustomerRepository customers;

    public Scorer(CustomerRepository customers) {
        this.customers = customers;
    }

    /** Looks the customer name up. Use {@link #score(Payment, Invoice, String)} when the name is at hand. */
    public double score(Payment p, Invoice invoice) {
        String name = customers == null ? null
                : customers.findById(invoice.getCustomerId()).map(c -> c.getName()).orElse(null);
        return score(p, invoice, name);
    }

    public double score(Payment p, Invoice invoice, String customerName) {
        double name = nameSimilarity(p.getPayer(), customerName);
        double amount = amountCloseness(p.getAmount(), invoice.getRemaining());
        String number = MatchText.key(invoice.getNumber());
        double base = keyBase(p, number);
        double nearKey = base > 0 ? 1.0 : nearKey(p, number);
        double fuzzy = Math.min(1.0, NAME_WEIGHT * name + AMOUNT_WEIGHT * amount + NEAR_KEY_WEIGHT * nearKey);
        double score = base > 0 ? base + (1.0 - base) * fuzzy : FUZZY_CAP * fuzzy;
        return Math.max(0.0, Math.min(1.0, score));
    }

    /** The reasons that are decided by the payment and the invoice alone (the exact key hits). */
    static List<MatchReason> keyReasons(Payment p, Invoice invoice) {
        String number = MatchText.key(invoice.getNumber());
        List<MatchReason> out = new ArrayList<>();
        if (number.length() < MatchText.MIN_KEY_CHARS) return out;
        if (number.equals(MatchText.key(p.getUtr()))) out.add(MatchReason.UTR);
        if (number.equals(MatchText.key(p.getChequeNo()))) out.add(MatchReason.CHEQUE_NO);
        if (MatchText.referenceCandidates(p.getNarration()).contains(number)) {
            out.add(MatchReason.INVOICE_NO_IN_NARRATION);
        }
        return out;
    }

    private static double keyBase(Payment p, String number) {
        if (number.length() < MatchText.MIN_KEY_CHARS) return 0.0;
        if (number.equals(MatchText.key(p.getUtr())) || number.equals(MatchText.key(p.getChequeNo()))) {
            return UTR_CHEQUE_BASE;
        }
        if (MatchText.referenceCandidates(p.getNarration()).contains(number)) return NARRATION_BASE;
        return 0.0;
    }

    private static double nearKey(Payment p, String number) {
        if (number.length() < 4) return 0.0;
        for (String c : MatchText.referenceCandidates(p.getNarration())) {
            if (Math.abs(c.length() - number.length()) <= 2
                    && MatchText.levenshtein(c, number) <= Math.min(2, number.length() / 3)) {
                return 1.0;
            }
        }
        return 0.0;
    }

    /** Best of the straight and the token sorted Jaro-Winkler on normalised names, 0 when either is empty. */
    static double nameSimilarity(String payer, String customerName) {
        List<String> a = MatchText.nameTokens(payer);
        List<String> b = MatchText.nameTokens(customerName);
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        double straight = JaroWinkler.similarity(String.join(" ", a), String.join(" ", b));
        List<String> sa = new ArrayList<>(a);
        List<String> sb = new ArrayList<>(b);
        Collections.sort(sa);
        Collections.sort(sb);
        double sorted = JaroWinkler.similarity(String.join(" ", sa), String.join(" ", sb));
        return Math.max(straight, sorted);
    }

    static double amountCloseness(BigDecimal payment, BigDecimal remaining) {
        if (payment == null || remaining == null || payment.signum() <= 0 || remaining.signum() <= 0) return 0.0;
        if (payment.compareTo(remaining) == 0) return 1.0;
        double r = payment.subtract(remaining).abs().divide(remaining, MathContext.DECIMAL64).doubleValue();
        if (r <= ONE_PERCENT.doubleValue()) return 1.0 - 5.0 * r;
        return 0.95 / (1.0 + 10.0 * (r - ONE_PERCENT.doubleValue()));
    }
}
