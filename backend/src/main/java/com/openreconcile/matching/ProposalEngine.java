package com.openreconcile.matching;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.CustomerRepository;
import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentRepository;
import com.openreconcile.domain.PaymentStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the proposal for one payment: candidate invoices ({@link CandidateFinder}), one invoice or a group
 * of invoices that adds up ({@link CombinationFinder}), classification ({@link MatchClassifier}) and, when a
 * payment falls short of an invoice, other payments that complete it (MULTI_PAYMENT). It only reads. Saving is
 * {@link ProposalStore}'s job.
 *
 * <p>Order of preference:
 * <ol>
 *   <li>Balanced proposals (EXACT with one invoice, SPLIT with several invoices of one customer that add up
 *       within AMOUNT_TOLERANCE). The one with the highest confidence wins, a single invoice on a tie.</li>
 *   <li>Otherwise the best scored candidate alone: OVERPAYMENT or UNDERPAYMENT.</li>
 *   <li>For an invoice that is larger than this payment (one of the first {@value #MAX_ANCHORS} candidates), a
 *       set of 2..MAX_SPLIT_INVOICES payments that together equal the invoice remaining beats the single
 *       OVERPAYMENT or UNDERPAYMENT (MULTI_PAYMENT). Only payments that are NEW qualify, so a payment already in a
 *       proposal is never reused. They must have the same currency and lie within DATE_WINDOW_DAYS of this
 *       payment. When both payers are known they must be the same name (similarity 0.85 or more).</li>
 * </ol>
 * Candidates below {@value #MIN_CANDIDATE_SCORE} are noise (a full text only or edit distance only hit with no
 * name or amount fit) and are dropped, which leaves the payment without a proposal. A split only mixes
 * invoices of one customer. The work is bounded: at most 5 customer groups of 50 invoices, at most 60 partner
 * payments, all inside the time budget given by the caller.
 */
@Component
public class ProposalEngine {
    static final double MIN_CANDIDATE_SCORE = 0.30;
    static final double SAME_PAYER = 0.85;
    static final int MAX_GROUPS = 5;
    static final int MAX_ANCHORS = 3;
    static final int MAX_PARTNERS = 60;
    static final int PARTNER_FETCH = 200;

    private final CandidateFinder finder;
    private final CombinationFinder combinations;
    private final MatchClassifier classifier;
    private final PaymentRepository payments;
    private final CustomerRepository customers;
    private final Scorer scorer;
    private final SettingsService settings;

    public ProposalEngine(CandidateFinder finder, CombinationFinder combinations, MatchClassifier classifier,
                          PaymentRepository payments, CustomerRepository customers, Scorer scorer,
                          SettingsService settings) {
        this.finder = finder;
        this.combinations = combinations;
        this.classifier = classifier;
        this.payments = payments;
        this.customers = customers;
        this.scorer = scorer;
        this.settings = settings;
    }

    /** Empty when the payment is not NEW and proposable, or nothing plausible was found. */
    @Transactional(readOnly = true)
    public Optional<MatchProposal> propose(Payment p, Duration budget) {
        boolean[] timedOut = new boolean[1];
        Optional<MatchProposal> result = compute(p, budget, timedOut);
        if (timedOut[0]) {
            return result.map(m -> m.withEvidence("a combination search hit the time limit, other splits or "
                    + "payment sets may exist that were not looked at"));
        }
        return result;
    }

    private Optional<MatchProposal> compute(Payment p, Duration budget, boolean[] timedOut) {
        if (p.getStatus() != PaymentStatus.NEW || !p.isProposable() || p.isReturnEntry() || p.isNeedsManualEntry()
                || p.getAmount() == null || p.getAmount().signum() <= 0) {
            return Optional.empty();
        }
        long deadline = System.nanoTime() + Math.max(0L, budget.toNanos());
        long tol = MinorUnits.toleranceUnits(settings.getDecimal(SettingKey.AMOUNT_TOLERANCE));
        int maxSplit = settings.getInt(SettingKey.MAX_SPLIT_INVOICES);

        List<ScoredInvoice> candidates = new ArrayList<>();
        for (ScoredInvoice s : finder.invoicesFor(p)) {
            if (s.score() >= MIN_CANDIDATE_SCORE && s.invoice().getRemaining().signum() > 0) candidates.add(s);
        }
        if (candidates.isEmpty()) return Optional.empty();

        long amount = MinorUnits.toUnits(p.getAmount());
        List<MatchProposal> balanced = new ArrayList<>();
        for (ScoredInvoice s : candidates) {
            if (Math.abs(amount - MinorUnits.toUnits(s.invoice().getRemaining())) <= tol) {
                balanced.add(single(p, s, tol));
                break;   // the list is best score first
            }
        }
        if (maxSplit >= 2) addSplits(p, candidates, maxSplit, tol, deadline, balanced, timedOut);
        if (!balanced.isEmpty()) {
            MatchProposal best = balanced.get(0);
            for (MatchProposal m : balanced) if (m.confidence() > best.confidence()) best = m;
            return Optional.of(best);
        }

        MatchProposal top = single(p, candidates.get(0), tol);
        if (maxSplit >= 2) {
            Optional<MatchProposal> multi = multiPayment(p, candidates, maxSplit, tol, deadline, timedOut);
            // A multi payment must be stronger than the single proposal, or the single one stays.
            if (multi.isPresent() && multi.get().confidence() > top.confidence()) return multi;
        }
        return Optional.of(top);
    }

    private MatchProposal single(Payment p, ScoredInvoice s, long tol) {
        MatchResult r = classifier.classify(p, List.of(s.invoice()), tol);
        return MatchProposal.forPayment(p, List.of(s), r, tol);
    }

    private void addSplits(Payment p, List<ScoredInvoice> candidates, int maxSplit, long tol, long deadline,
                           List<MatchProposal> out, boolean[] timedOut) {
        Map<Long, List<ScoredInvoice>> byCustomer = new LinkedHashMap<>();
        for (ScoredInvoice s : candidates) byCustomer.computeIfAbsent(s.invoice().getCustomerId(), k -> new ArrayList<>()).add(s);
        int groups = 0;
        for (List<ScoredInvoice> group : byCustomer.values()) {
            if (group.size() < 2) continue;
            if (groups++ == MAX_GROUPS) break;
            Duration left = Duration.ofNanos(Math.max(0L, deadline - System.nanoTime()));
            List<Invoice> invoices = group.stream().map(ScoredInvoice::invoice).toList();
            CombinationFinder.Combos result = combinations.findResult(p.getAmount(), invoices, maxSplit, left, System::nanoTime);
            if (result.timedOut()) timedOut[0] = true;
            List<List<Invoice>> found = result.combinations();
            if (found.isEmpty()) continue;
            Map<Long, ScoredInvoice> byId = new LinkedHashMap<>();
            for (ScoredInvoice s : group) byId.put(s.invoice().getId(), s);
            List<ScoredInvoice> chosen = new ArrayList<>();
            for (Invoice inv : found.get(0)) chosen.add(byId.get(inv.getId()));
            MatchResult r = classifier.classify(p, found.get(0), tol);
            out.add(MatchProposal.forPayment(p, chosen, r, tol));
        }
    }

    /** Other NEW payments that, together with this one, pay one of the best invoices for this payment. */
    private Optional<MatchProposal> multiPayment(Payment p, List<ScoredInvoice> candidates, int maxPayments,
                                                 long tol, long deadline, boolean[] timedOut) {
        long amount = MinorUnits.toUnits(p.getAmount());
        int window = settings.getInt(SettingKey.DATE_WINDOW_DAYS);
        List<Payment> pool = null;
        MatchProposal best = null;
        int anchors = 0;
        for (ScoredInvoice anchor : candidates) {
            if (anchors == MAX_ANCHORS || System.nanoTime() - deadline > 0) break;
            long remaining = MinorUnits.toUnits(anchor.invoice().getRemaining());
            if (remaining - amount <= tol) continue;   // not short of this invoice
            anchors++;
            if (pool == null) {
                pool = payments.findPartnerCandidates(p.getCurrency(), p.getDate().minusDays(window),
                        p.getDate().plusDays(window), p.getId(), p.getDate(), PARTNER_FETCH);
            }
            String customerName = customers.findById(anchor.invoice().getCustomerId()).map(c -> c.getName()).orElse(null);
            long need = remaining - amount;
            List<Payment> partners = new ArrayList<>();
            List<Double> partnerScores = new ArrayList<>();
            List<Payment> sorted = new ArrayList<>(pool);
            sorted.sort(Comparator.comparingLong((Payment x) -> Math.abs(java.time.temporal.ChronoUnit.DAYS.between(p.getDate(), x.getDate())))
                    .thenComparing(Payment::getId));
            for (Payment x : sorted) {
                if (partners.size() == MAX_PARTNERS) break;
                long xa;
                try {
                    xa = MinorUnits.toUnits(x.getAmount());
                } catch (ArithmeticException e) {
                    continue;
                }
                if (xa <= 0 || xa > need + tol) continue;
                if (!samePayer(p, x)) continue;
                double s = scorer.score(x, anchor.invoice(), customerName);
                if (s < MIN_CANDIDATE_SCORE) continue;
                partners.add(x);
                partnerScores.add(s);
            }
            if (partners.isEmpty()) continue;
            long[] units = partners.stream().mapToLong(x -> MinorUnits.toUnits(x.getAmount())).toArray();
            Duration left = Duration.ofNanos(Math.max(0L, deadline - System.nanoTime()));
            CombinationFinder.Subsets result = CombinationFinder.subsets(units, need, tol, 1,
                    Math.min(maxPayments - 1, units.length), left, System::nanoTime);
            if (result.timedOut()) timedOut[0] = true;
            List<int[]> found = result.found();
            int[] pick = null;
            for (int[] combo : found) {
                boolean free = true;
                for (int idx : combo) {
                    if (hasBetterMatchOfItsOwn(partners.get(idx), partnerScores.get(idx), tol)) {
                        free = false;
                        break;
                    }
                }
                if (free) {
                    pick = combo;
                    break;
                }
            }
            if (pick == null) continue;
            List<Payment> set = new ArrayList<>();
            List<Double> scores = new ArrayList<>();
            set.add(p);
            scores.add(anchor.score());
            long sum = amount;
            for (int idx : pick) {
                set.add(partners.get(idx));
                scores.add(partnerScores.get(idx));
                sum += units[idx];
            }
            MatchProposal m = MatchProposal.forMultiPayment(set, anchor, scores, MinorUnits.fromUnits(sum - remaining));
            if (best == null || m.confidence() > best.confidence()) best = m;
        }
        return Optional.ofNullable(best);
    }

    /**
     * True when the partner payment has a candidate of its own that is an exact amount match or a UTR or
     * cheque hit and scores higher than the partner does against the anchor invoice. Such a payment belongs
     * to that match and is not taken for a MULTI_PAYMENT set.
     */
    private boolean hasBetterMatchOfItsOwn(Payment partner, double scoreAgainstAnchor, long tol) {
        long amount = MinorUnits.toUnits(partner.getAmount());
        for (ScoredInvoice s : finder.invoicesFor(partner)) {
            if (s.score() <= scoreAgainstAnchor) return false;   // best first: nothing better follows
            boolean exact = Math.abs(amount - MinorUnits.toUnits(s.invoice().getRemaining())) <= tol;
            boolean key = s.reasons().contains(MatchReason.UTR) || s.reasons().contains(MatchReason.CHEQUE_NO);
            if (exact || key) return true;
        }
        return false;
    }

    private static boolean samePayer(Payment a, Payment b) {
        // Both payers must be known: a blank payer does not identify a customer.
        if (a.getPayer() == null || a.getPayer().isBlank() || b.getPayer() == null || b.getPayer().isBlank()) return false;
        return Scorer.nameSimilarity(a.getPayer(), b.getPayer()) >= SAME_PAYER;
    }
}
