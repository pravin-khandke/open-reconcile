package com.openreconcile.matching;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.InvoiceRepository;
import com.openreconcile.domain.Payment;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds the open invoices a payment may belong to. Stages run in this order and every hit is merged by
 * invoice id, keeping the reasons in stage order:
 * <ol>
 *   <li>{@code UTR}: invoice number equals the payment UTR (case and separators ignored).</li>
 *   <li>{@code CHEQUE_NO}: invoice number equals the cheque number.</li>
 *   <li>{@code INVOICE_NO_IN_NARRATION}: an invoice number appears in the narration (3 characters or more).</li>
 *   <li>{@code TRIGRAM_NAME}: customer name similar to the payer, pg_trgm {@code %}, threshold 0.3.</li>
 *   <li>{@code LEVENSHTEIN_INVOICE_NO}: invoice number within a small edit distance of a narration word.</li>
 *   <li>{@code FULLTEXT}: see {@link #FULLTEXT_SQL}.</li>
 * </ol>
 * The schema carries an invoice reference only as {@code invoice.number}, so the UTR, cheque and narration
 * stages are lookups on the normalised invoice number (index {@code idx_invoice_number_norm}). They are not
 * limited by the date window. The other stages are, and the optional customer id restricts them too.
 *
 * <p>Only invoices with {@code remaining > 0} in the payment currency are returned. Payments that are
 * not proposable (returns, debits, manual entry) get an empty list. The list is sorted by
 * {@link Scorer} score, highest first, and capped at {@value #MAX_RESULTS}.
 *
 * <p>All user text reaches SQL as bound parameters. Narration and payer are clipped to
 * {@link MatchText#MAX_TEXT_CHARS} characters first.
 */
@Component
public class CandidateFinder {
    static final int MAX_RESULTS = 50;
    /** Rows read per stage, so one broad stage cannot return thousands of invoices. */
    static final int STAGE_LIMIT = 200;
    static final int MAX_LEVENSHTEIN_TOKENS = 8;
    static final int MIN_LEVENSHTEIN_TOKEN = 4;
    static final int MAX_FULLTEXT_TERMS = 4;

    /** Same expression as the index idx_invoice_number_norm in V11. */
    static final String NORM = "regexp_replace(lower(i.number), '[^a-z0-9]', '', 'g')";
    private static final String FROM = "SELECT i.id, c.name FROM invoice i JOIN customer c ON c.id = i.customer_id";
    private static final String OPEN = "i.remaining > 0 AND i.currency = ?";
    private static final String WINDOW = " AND (i.due_date BETWEEN ? AND ? OR i.issue_date BETWEEN ? AND ?)";
    private static final String CUSTOMER = " AND i.customer_id = ?";
    private static final String LIMIT = " LIMIT " + STAGE_LIMIT;
    private static final String NEAREST = " ORDER BY abs(i.due_date - ?::date), i.id" + LIMIT;

    static final String KEY_SQL = FROM + " WHERE " + NORM + " = ANY(?) AND " + OPEN + " ORDER BY i.id" + LIMIT;

    /**
     * Customers whose name resembles the payer. {@code %} uses the index idx_customer_name_trgm. Its
     * threshold is the session setting pg_trgm.similarity_threshold, so {@link #invoicesFor} first runs
     * {@code set_config(..., '0.3', true)} in the same transaction (local, so no connection keeps it).
     * pg_trgm already ignores case and punctuation on both sides.
     */
    static final String CUSTOMER_TRIGRAM_SQL = "SELECT id, name FROM customer WHERE name % ?";
    static final String TRIGRAM_SQL = "SELECT i.id, c.name FROM invoice i JOIN (" + CUSTOMER_TRIGRAM_SQL
            + ") c ON c.id = i.customer_id WHERE " + OPEN;

    static final String LEVENSHTEIN_SQL = FROM + " JOIN unnest(?::text[]) AS t(tok)"
            + " ON length(" + NORM + ") BETWEEN length(t.tok) - 2 AND length(t.tok) + 2"
            + " AND " + NORM + " <> t.tok"
            + " AND levenshtein(" + NORM + ", t.tok) <= least(2, length(t.tok) / 3)"
            + " WHERE " + OPEN;

    /**
     * Narration text exists only on payments (the invoice table has no text column), so this stage
     * learns from history. It finds earlier, human approved payments whose narration contains all the
     * terms of this one, takes the customers they were allocated to, and proposes those customers'
     * open invoices. The tsvector expression is exactly the one of idx_payment_narration_fts.
     */
    static final String PAST_PAYMENTS_SQL = "SELECT id FROM payment"
            + " WHERE to_tsvector('simple', coalesce(narration,'')) @@ plainto_tsquery('simple', ?)"
            + " AND id <> ? AND status IN ('APPROVED','EXPORTED')";
    static final String FULLTEXT_SQL = FROM + " WHERE i.customer_id IN ("
            + "SELECT inv.customer_id FROM allocation a JOIN invoice inv ON inv.id = a.invoice_id"
            + " WHERE a.payment_id IN (" + PAST_PAYMENTS_SQL + ")) AND " + OPEN;

    private static final Pattern WORDS = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final JdbcTemplate jdbc;
    private final InvoiceRepository invoices;
    private final SettingsService settings;
    private final Scorer scorer;

    public CandidateFinder(JdbcTemplate jdbc, InvoiceRepository invoices, SettingsService settings, Scorer scorer) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.settings = settings;
        this.scorer = scorer;
    }

    @Transactional(readOnly = true)
    public List<ScoredInvoice> invoicesFor(Payment p) {
        return find(p, null);
    }

    /** As {@link #invoicesFor(Payment)}, restricting the date window stages to one identified customer. */
    @Transactional(readOnly = true)
    public List<ScoredInvoice> invoicesFor(Payment p, Long customerId) {
        return find(p, customerId);
    }

    private List<ScoredInvoice> find(Payment p, Long customerId) {
        if (!p.isProposable() || p.isNeedsManualEntry() || p.isReturnEntry()) return List.of();
        String currency = p.getCurrency();
        Map<Long, Hit> hits = new LinkedHashMap<>();

        String utr = MatchText.key(p.getUtr());
        if (utr.length() >= MatchText.MIN_KEY_CHARS) {
            collect(hits, MatchReason.UTR, KEY_SQL, array(List.of(utr)), currency);
        }
        String cheque = MatchText.key(p.getChequeNo());
        if (cheque.length() >= MatchText.MIN_KEY_CHARS) {
            collect(hits, MatchReason.CHEQUE_NO, KEY_SQL, array(List.of(cheque)), currency);
        }
        Set<String> refs = MatchText.referenceCandidates(p.getNarration());
        if (!refs.isEmpty()) {
            collect(hits, MatchReason.INVOICE_NO_IN_NARRATION, KEY_SQL, array(refs), currency);
        }

        int days = settings.getInt(SettingKey.DATE_WINDOW_DAYS);
        LocalDate from = p.getDate().minusDays(days);
        LocalDate to = p.getDate().plusDays(days);

        String payerName = MatchText.normalizedName(p.getPayer());
        if (payerName.length() >= MatchText.MIN_KEY_CHARS) {
            jdbc.queryForObject("SELECT set_config('pg_trgm.similarity_threshold', '0.3', true)", String.class);
            fuzzy(hits, MatchReason.TRIGRAM_NAME, TRIGRAM_SQL, payerName, currency, from, to, customerId);
        }
        List<String> tokens = levenshteinTokens(refs);
        if (!tokens.isEmpty()) {
            fuzzy(hits, MatchReason.LEVENSHTEIN_INVOICE_NO, LEVENSHTEIN_SQL, array(tokens), currency, from, to,
                    customerId);
        }
        String terms = fulltextTerms(p.getNarration());
        if (!terms.isEmpty()) {
            // The parameters before the currency are the tsquery text and the payment id to exclude.
            long self = p.getId() == null ? -1L : p.getId();
            String sql = FULLTEXT_SQL + WINDOW + (customerId == null ? "" : CUSTOMER) + NEAREST;
            List<Object> args = new ArrayList<>(List.of(terms, self, currency, from, to, from, to));
            if (customerId != null) args.add(customerId);
            args.add(p.getDate());
            collect(hits, MatchReason.FULLTEXT, sql, args.toArray());
        }
        return rank(p, hits, refs);
    }

    private List<ScoredInvoice> rank(Payment p, Map<Long, Hit> hits, Set<String> refs) {
        if (hits.isEmpty()) return List.of();
        Map<Long, Invoice> byId = new LinkedHashMap<>();
        for (Invoice i : invoices.findAllById(hits.keySet())) byId.put(i.getId(), i);
        List<ScoredInvoice> out = new ArrayList<>();
        for (Map.Entry<Long, Hit> e : hits.entrySet()) {
            Invoice inv = byId.get(e.getKey());
            if (inv == null) continue;
            out.add(new ScoredInvoice(inv, scorer.score(p, inv, e.getValue().customerName, refs),
                    List.copyOf(e.getValue().reasons)));
        }
        out.sort(Comparator.comparingDouble(ScoredInvoice::score).reversed()
                .thenComparing(s -> s.invoice().getId()));
        return out.size() > MAX_RESULTS ? List.copyOf(out.subList(0, MAX_RESULTS)) : List.copyOf(out);
    }

    /** Runs a stage whose SQL is {@code base + WINDOW [+ CUSTOMER] + NEAREST}. {@code lead} is its first parameter. */
    private void fuzzy(Map<Long, Hit> hits, MatchReason reason, String base, Object lead, String currency,
                       LocalDate from, LocalDate to, Long customerId) {
        String sql = base + WINDOW + (customerId == null ? "" : CUSTOMER) + NEAREST;
        List<Object> args = new ArrayList<>(List.of(lead, currency, from, to, from, to));
        if (customerId != null) args.add(customerId);
        args.add(to.minusDays((to.toEpochDay() - from.toEpochDay()) / 2));
        collect(hits, reason, sql, args.toArray());
    }

    private void collect(Map<Long, Hit> hits, MatchReason reason, String sql, Object... args) {
        jdbc.query(sql, ps -> bind(ps, args), rs -> {
            long id = rs.getLong(1);
            Hit h = hits.get(id);
            if (h == null) hits.put(id, h = new Hit(rs.getString(2)));
            h.reasons.add(reason);
        });
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            if (a instanceof String[] arr) ps.setArray(i + 1, ps.getConnection().createArrayOf("text", arr));
            else ps.setObject(i + 1, a);
        }
    }

    private static String[] array(java.util.Collection<String> values) {
        return values.toArray(new String[0]);
    }

    /** Narration words that look like invoice numbers: 4 characters or more with a digit, at most 8. */
    static List<String> levenshteinTokens(Set<String> refs) {
        List<String> out = new ArrayList<>();
        for (String r : refs) {
            if (r.length() >= MIN_LEVENSHTEIN_TOKEN && r.chars().anyMatch(Character::isDigit)) {
                out.add(r);
                if (out.size() == MAX_LEVENSHTEIN_TOKENS) break;
            }
        }
        return out;
    }

    /** The first few distinct words (3+ characters, not only digits) of the narration, space separated. */
    static String fulltextTerms(String narration) {
        Set<String> terms = new LinkedHashSet<>();
        for (String w : WORDS.split(MatchText.clip(narration).toLowerCase(Locale.ROOT))) {
            if (w.length() >= 3 && !w.chars().allMatch(Character::isDigit)) {
                terms.add(w);
                if (terms.size() == MAX_FULLTEXT_TERMS) break;
            }
        }
        return String.join(" ", terms);
    }

    private static final class Hit {
        final String customerName;
        final Set<MatchReason> reasons = new LinkedHashSet<>();

        Hit(String customerName) {
            this.customerName = customerName;
        }
    }
}
