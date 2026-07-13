package com.openreconcile.review;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchHistoryRecorder;
import com.openreconcile.ingest.NumberDateParsing;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewData.Group;
import com.openreconcile.review.ReviewData.PaymentRow;
import com.openreconcile.review.ReviewModels.EditRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Edits the fields of a payment.
 *
 * <ul>
 *   <li>Only NEW, PROPOSED and UNMATCHED payments can be edited. Approved or exported ones must be reopened first.</li>
 *   <li>An edit changing amount, currency, date, payer, utr, cheque number or reference of a PROPOSED payment removes
 *       its proposal (the payments of a MULTI_PAYMENT proposal all go back to NEW) so the matching job proposes
 *       again. If a reviewer already edited the proposal (links) the proposal is kept, except that an amount,
 *       currency or direction change is refused until the invoices are unlinked: links a person made are never
 *       dropped silently.</li>
 *   <li>A row OCR could not read (needs manual entry) becomes NEW and proposable only when one edit supplies an
 *       amount above zero, a valid date and direction CREDIT. The fields the reviewer typed are moved from the
 *       {@code low} list to a {@code manual} list in {@code ocr_confidence}.</li>
 * </ul>
 */
@Component
class ReviewEdits {
    static final int MAX_PAYER = 255;
    static final int MAX_UTR = 64;
    static final int MAX_CHEQUE = 32;
    static final int MAX_REFERENCE = 255;
    static final int MAX_NARRATION = 1000;
    private static final BigDecimal MAX_AMOUNT = BigDecimal.TEN.pow(15);
    private static final LocalDate MIN_DATE = LocalDate.of(1990, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);

    private final JdbcTemplate jdbc;
    private final ReviewData data;
    private final SettingsService settings;
    private final ProposalStore store;
    private final MatchHistoryRecorder history;

    ReviewEdits(JdbcTemplate jdbc, ReviewData data, SettingsService settings, ProposalStore store,
                MatchHistoryRecorder history) {
        this.jdbc = jdbc;
        this.data = data;
        this.settings = settings;
        this.store = store;
        this.history = history;
    }

    /** Trims, checks the length and rejects control characters. Empty becomes null. */
    static String text(String field, String value, int max) {
        if (value == null) return null;
        String t = value.trim();
        if (t.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            throw ReviewException.badRequest(field + " must not contain control characters");
        }
        if (t.length() > max) throw ReviewException.badRequest(field + " is too long, the limit is " + max + " characters");
        return t.isEmpty() ? null : t;
    }

    static BigDecimal amount(String raw) {
        BigDecimal a;
        try {
            a = NumberDateParsing.parseAmount(raw);
        } catch (RuntimeException e) {
            throw ReviewException.badRequest("amount is not a valid number");
        }
        return checkAmount(a);
    }

    /** Above zero, at most 4 decimals and below 10^15. */
    static BigDecimal checkAmount(BigDecimal a) {
        if (a == null || a.signum() <= 0) throw ReviewException.badRequest("amount must be greater than zero");
        if (a.compareTo(MAX_AMOUNT) >= 0) throw ReviewException.badRequest("amount is too large");
        if (a.stripTrailingZeros().scale() > 4) throw ReviewException.badRequest("amount has more than 4 decimals");
        return a.setScale(4, java.math.RoundingMode.UNNECESSARY);
    }

    private LocalDate date(String raw) {
        LocalDate d;
        try {
            d = NumberDateParsing.parseDate(raw.trim(), "yyyy-MM-dd");
        } catch (RuntimeException e) {
            throw ReviewException.badRequest("date must be a real date written yyyy-MM-dd");
        }
        if (d.isBefore(MIN_DATE) || d.isAfter(MAX_DATE)) throw ReviewException.badRequest("date is out of range");
        return d;
    }

    private String currency(String raw) {
        String c = raw.trim().toUpperCase(Locale.ROOT);
        if (!SettingKey.parseCurrencies(settings.get(SettingKey.ENABLED_CURRENCIES)).contains(c)) {
            throw ReviewException.badRequest("currency " + (c.length() > 3 ? "" : c) + " is not enabled");
        }
        return c;
    }

    void edit(long id, EditRequest r, String actor) {
        if (r == null) throw ReviewException.badRequest("a request body is required");
        if (r.version() == null) throw ReviewException.badRequest("version is required");
        // ---- validate everything before any lock is taken
        boolean setPayer = r.payer() != null, setCheque = r.chequeNo() != null, setUtr = r.utr() != null,
                setRef = r.reference() != null, setNarr = r.narration() != null;
        String payer = text("payer", r.payer(), MAX_PAYER);
        String chequeNo = text("chequeNo", r.chequeNo(), MAX_CHEQUE);
        String utr = text("utr", r.utr(), MAX_UTR);
        String reference = text("reference", r.reference(), MAX_REFERENCE);
        String narration = text("narration", r.narration(), MAX_NARRATION);
        BigDecimal amount = r.amount() == null ? null : amount(r.amount());
        LocalDate date = r.date() == null ? null : date(r.date());
        String currency = r.currency() == null ? null : currency(r.currency());
        String direction = null;
        if (r.direction() != null) {
            direction = r.direction().trim().toUpperCase(Locale.ROOT);
            if (!direction.equals("CREDIT") && !direction.equals("DEBIT")) {
                throw ReviewException.badRequest("direction must be CREDIT or DEBIT");
            }
        }

        Group g = data.lock(id);
        PaymentRow p = g.self();
        ReviewData.checkVersion(p, r.version());
        switch (p.status()) {
            case "NEW", "PROPOSED", "UNMATCHED" -> { }
            case "APPROVED" -> throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is approved, reopen it before editing");
            default -> throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " is " + p.status().toLowerCase(Locale.ROOT)
                    + " and cannot be edited");
        }

        String newPayer = setPayer ? payer : p.payer();
        BigDecimal newAmount = amount != null ? amount : p.amount();
        String newCurrency = currency != null ? currency : p.currency();
        LocalDate newDate = date != null ? date : p.date();
        String newCheque = setCheque ? chequeNo : p.chequeNo();
        String newUtr = setUtr ? utr : p.utr();
        String newRef = setRef ? reference : p.reference();
        String newNarr = setNarr ? narration : p.narration();

        Map<String, Object> changes = new LinkedHashMap<>();
        ReviewData.diff(changes, "payer", p.payer(), newPayer);
        ReviewData.diff(changes, "amount", p.amount(), newAmount);
        ReviewData.diff(changes, "currency", p.currency(), newCurrency);
        ReviewData.diff(changes, "date", p.date(), newDate);
        ReviewData.diff(changes, "chequeNo", p.chequeNo(), newCheque);
        ReviewData.diff(changes, "utr", p.utr(), newUtr);
        ReviewData.diff(changes, "reference", p.reference(), newRef);
        ReviewData.diff(changes, "narration", p.narration(), newNarr);

        // ---- direction, manual entry and the resulting status
        boolean proposable = p.proposable();
        boolean needsManual = p.needsManualEntry();
        String status = p.status();
        String oldDirection = needsManual ? "UNKNOWN" : p.proposable() ? "CREDIT" : "DEBIT";
        List<String> typedFields = new ArrayList<>();
        if (setPayer && p.ocrConfidence() != null) typedFields.add("payer");
        if (amount != null && p.ocrConfidence() != null) typedFields.add("amount");
        if (date != null && p.ocrConfidence() != null) typedFields.add("date");
        if (setCheque && p.ocrConfidence() != null) typedFields.add("chequeNo");
        if ("CREDIT".equals(direction)) {
            if (p.returnEntry()) throw ReviewException.conflict("ILLEGAL_STATE", "a return or reversal cannot be treated as a credit");
            if (needsManual) {
                if (amount != null && date != null) {
                    proposable = true;
                    needsManual = false;
                    status = "NEW";
                }
            } else if (!proposable) {
                proposable = true;
                if (status.equals("UNMATCHED") && !p.unmatchedByDecision()) status = "NEW";
            }
        } else if ("DEBIT".equals(direction) && proposable) {
            proposable = false;
            if (status.equals("NEW") || status.equals("PROPOSED")) status = "UNMATCHED";
        }
        String newDirection = needsManual ? "UNKNOWN" : proposable ? "CREDIT" : "DEBIT";
        ReviewData.diff(changes, "direction", oldDirection, newDirection);

        // ---- the proposal of a proposed payment
        List<Long> touchedInvoices = List.of();
        List<Long> sentBack = List.of();
        boolean matchKeys = changes.containsKey("amount") || changes.containsKey("currency") || changes.containsKey("date")
                || changes.containsKey("payer") || changes.containsKey("utr") || changes.containsKey("chequeNo")
                || changes.containsKey("reference") || (changes.containsKey("direction") && !proposable);
        boolean keepProposal = false;
        if (p.status().equals("PROPOSED") && g.proposalId() != null && matchKeys) {
            boolean edited = Boolean.TRUE.equals(jdbc.queryForObject("SELECT edited FROM proposal WHERE id = ?", Boolean.class, g.proposalId()));
            if (edited) {
                if (changes.containsKey("amount") || changes.containsKey("currency") || !proposable) {
                    throw ReviewException.conflict("ILLEGAL_STATE", "payment " + id + " has invoices linked by a reviewer,"
                            + " unlink them before changing its amount, currency or direction");
                }
                keepProposal = true;
            } else {
                sentBack = new ArrayList<>(g.payments().keySet());
                Map<String, Object> extras = new LinkedHashMap<>();
                extras.put("reason", "payment edited");
                extras.put("editedPaymentId", id);
                extras.put("changedFields", new ArrayList<>(changes.keySet()));
                history.record(g.proposalId(), MatchEvent.EXPIRED, actor, "REVIEWER", extras);
                touchedInvoices = data.dropProposal(g.proposalId(), sentBack);
                if (status.equals("PROPOSED")) status = "NEW";
            }
        }
        ReviewData.diff(changes, "status", p.status(), status);
        if (needsManual != p.needsManualEntry()) ReviewData.diff(changes, "needsManualEntry", p.needsManualEntry(), needsManual);

        String ocr = p.ocrConfidence();
        if (!typedFields.isEmpty()) {
            List<String> toMark = new ArrayList<>();
            List<String> low = ReviewData.stringList(ocr, "low");
            for (String f : typedFields) if (low.contains(f) || changes.containsKey(f)) toMark.add(f);
            if (!toMark.isEmpty()) {
                ocr = ReviewData.markManual(ocr, toMark);
                changes.put("manuallyCorrected", ReviewData.change(null, String.join(",", toMark)));
            }
        }
        if (changes.isEmpty()) return;

        jdbc.update("UPDATE payment SET payer = ?, amount = ?, currency = ?, date = ?, cheque_no = ?, utr = ?, reference = ?,"
                        + " narration = ?, proposable = ?, needs_manual_entry = ?, status = ?, ocr_confidence = ?::jsonb,"
                        + " version = version + 1 WHERE id = ?",
                newPayer, newAmount, newCurrency, newDate, newCheque, newUtr, newRef, newNarr, proposable, needsManual,
                status, ocr, id);
        List<Long> others = new ArrayList<>(sentBack);
        others.remove(Long.valueOf(id));
        if (!others.isEmpty()) data.bump(others);
        for (Long other : others) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("status", ReviewData.change("PROPOSED", "NEW"));
            d.put("because", "payment " + id + " of the same proposal was edited");
            data.audit(actor, "REVIEW_PROPOSAL_DROPPED", other, d);
        }
        if (!touchedInvoices.isEmpty()) store.refreshContested(touchedInvoices);
        if (keepProposal) store.refreshFingerprint(g.proposalId());
        data.audit(actor, "REVIEW_EDIT", id, changes);
    }
}
