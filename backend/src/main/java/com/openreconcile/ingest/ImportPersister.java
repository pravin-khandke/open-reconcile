package com.openreconcile.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.PaymentSource;
import com.openreconcile.domain.PaymentStatus;
import com.openreconcile.plugin.api.CustomerRecord;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.InvoiceRecord;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns the records a plugin returned into customers, invoices and payments. It runs inside the
 * caller's transaction (the job runner), so a failure anywhere leaves nothing behind.
 *
 * <p>Rows are written with JDBC batches of {@value #CHUNK}, so memory stays flat for large files (no JPA
 * entities pile up in a persistence context).
 *
 * <p>Duplicate payments are skipped when a non blank UTR already exists, or a non blank cheque number
 * with the same amount and date, or (ACH only) a non blank trace number with the same amount and date.
 * A null or blank key never matches another one. Known limitation: a statement row that has no UTR,
 * cheque number or reference has no row level key, so it is always imported. Importing two overlapping
 * statement exports can therefore double count such rows (for example two bank fees of the same amount
 * on one day). A check page whose amount OCR could not read (attribute {@code ocr.manual_entry}) is stored
 * UNMATCHED, not proposable and flagged needs_manual_entry, and it has no key either. Whole file hashing only catches byte identical files.
 */
@Component
public class ImportPersister {
    static final int CHUNK = 1000;
    private static final int MAX_WARNINGS = 200;
    private static final int MAX_INTEGER_DIGITS = 15;

    public record Outcome(int imported, int skipped, List<String> warnings) {}

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final SettingsService settings;

    public ImportPersister(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, SettingsService settings) {
        this.jdbc = jdbc;
        this.named = named;
        this.settings = settings;
    }

    /** Collects the counters and warnings of one run. */
    private static final class Run {
        final long importFileId;
        final String defaultCurrency;
        final Set<String> enabled;
        int imported;
        int skipped;
        int extraWarnings;
        final List<String> warnings = new ArrayList<>();

        Run(long importFileId, String defaultCurrency, Set<String> enabled) {
            this.importFileId = importFileId;
            this.defaultCurrency = defaultCurrency;
            this.enabled = enabled;
        }

        void warn(String w) {
            if (warnings.size() < MAX_WARNINGS) warnings.add(w);
            else extraWarnings++;
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome persist(long importFileId, ParseResult result, String defaultCurrency) {
        Run run = new Run(importFileId, defaultCurrency, SettingKey.parseCurrencies(settings.get(SettingKey.ENABLED_CURRENCIES)));
        customers(run, result.customers());
        invoices(run, result.invoices());
        payments(run, result.payments());
        for (String w : result.warnings()) run.warn(w);
        if (run.extraWarnings > 0) run.warnings.add("and " + run.extraWarnings + " more warnings");
        return new Outcome(run.imported, run.skipped, List.copyOf(run.warnings));
    }

    // ---- customers

    private void customers(Run run, List<CustomerRecord> list) {
        int n = 0;
        List<Object[]> batch = new ArrayList<>();
        for (CustomerRecord c : list) {
            n++;
            String ref = text(c.customerRef(), 64, "customer record " + n, "customerRef");
            if (ref == null) throw new ImportValidationException("customer record " + n + ": customerRef is missing");
            String name = text(c.name(), 255, "customer record " + n, "name");
            batch.add(new Object[] {ref, name == null ? ref : name});
            run.imported++;
            if (batch.size() == CHUNK) flushCustomers(batch);
        }
        flushCustomers(batch);
    }

    private void flushCustomers(List<Object[]> batch) {
        if (batch.isEmpty()) return;
        jdbc.batchUpdate("INSERT INTO customer(external_ref, name) VALUES (?, ?) "
                + "ON CONFLICT (external_ref) DO UPDATE SET name = EXCLUDED.name", batch);
        batch.clear();
    }

    // ---- invoices

    private void invoices(Run run, List<InvoiceRecord> list) {
        Set<String> seen = new HashSet<>();
        int noDueDate = 0;
        for (int from = 0; from < list.size(); from += CHUNK) {
            int to = Math.min(from + CHUNK, list.size());
            List<InvoiceRecord> chunk = list.subList(from, to);
            String[] numbers = new String[chunk.size()];
            String[] refs = new String[chunk.size()];
            for (int i = 0; i < chunk.size(); i++) {
                String where = "invoice record " + (from + i + 1);
                InvoiceRecord r = chunk.get(i);
                numbers[i] = text(r.invoiceNumber(), 64, where, "invoiceNumber");
                refs[i] = text(r.customerRef(), 64, where, "customerRef");
                if (numbers[i] == null) throw new ImportValidationException(where + ": invoiceNumber is missing");
                if (refs[i] == null) throw new ImportValidationException(where + ": customerRef is missing");
            }
            Set<String> existing = existingInvoiceNumbers(numbers);
            Map<String, Long> customerIds = resolveCustomers(run, refs);
            List<Object[]> batch = new ArrayList<>();
            for (int i = 0; i < chunk.size(); i++) {
                String where = "invoice record " + (from + i + 1);
                InvoiceRecord r = chunk.get(i);
                BigDecimal amount = checkAmount(r.amount(), where);
                String currency = currency(r.currency(), where, run);
                if (r.issueDate() == null) throw new ImportValidationException(where + ": issue date is missing");
                LocalDate due = r.dueDate();
                if (due == null) {
                    due = r.issueDate();
                    noDueDate++;
                }
                if (existing.contains(numbers[i]) || !seen.add(numbers[i])) {
                    run.skipped++;
                    run.warn(where + ": invoice " + numbers[i] + " already exists, skipped");
                    continue;
                }
                batch.add(new Object[] {customerIds.get(refs[i]), numbers[i], amount, currency, r.issueDate(), due, amount});
                run.imported++;
            }
            jdbc.batchUpdate("INSERT INTO invoice(customer_id, number, amount, currency, issue_date, due_date, remaining) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?)", batch);
        }
        if (noDueDate > 0) run.warn(noDueDate + " invoices had no due date, the issue date was used");
    }

    private Set<String> existingInvoiceNumbers(String[] numbers) {
        Set<String> out = new HashSet<>();
        named.query("SELECT number FROM invoice WHERE number IN (:n)",
                new MapSqlParameterSource("n", List.of(numbers)), rs -> {
                    out.add(rs.getString(1));
                });
        return out;
    }

    /** Looks the customers up, creating the missing ones with the reference as name (one warning each). */
    private Map<String, Long> resolveCustomers(Run run, String[] refs) {
        Set<String> wanted = new LinkedHashSet<>(List.of(refs));
        Map<String, Long> ids = lookupCustomers(wanted);
        List<Object[]> missing = new ArrayList<>();
        for (String ref : wanted) {
            if (!ids.containsKey(ref)) {
                missing.add(new Object[] {ref, ref});
                run.warn("customer " + ref + " was not found, created it with the reference as its name");
            }
        }
        if (!missing.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO customer(external_ref, name) VALUES (?, ?) ON CONFLICT (external_ref) DO NOTHING", missing);
            ids = lookupCustomers(wanted);
        }
        return ids;
    }

    private Map<String, Long> lookupCustomers(Set<String> refs) {
        Map<String, Long> ids = new HashMap<>();
        named.query("SELECT id, external_ref FROM customer WHERE external_ref IN (:r)",
                new MapSqlParameterSource("r", refs), rs -> {
                    ids.put(rs.getString(2), rs.getLong(1));
                });
        return ids;
    }

    // ---- payments

    private void payments(Run run, List<PaymentRecord> list) {
        Set<String> seen = new HashSet<>();
        for (int from = 0; from < list.size(); from += CHUNK) {
            int to = Math.min(from + CHUNK, list.size());
            List<PaymentRecord> chunk = list.subList(from, to);
            Set<String> existing = existingPaymentKeys(chunk);
            List<Object[]> batch = new ArrayList<>();
            for (int i = 0; i < chunk.size(); i++) {
                String where = "payment record " + (from + i + 1);
                PaymentRecord r = chunk.get(i);
                String utr = text(r.utr(), 64, where, "utr");
                String cheque = text(r.chequeNo(), 32, where, "chequeNo");
                String ref = text(r.reference(), 255, where, "reference");
                String payer = text(r.payer(), 255, where, "payer");
                String narration = r.narration() == null || r.narration().isBlank() ? null : r.narration().trim();
                if (r.amount() == null && r.date() == null && utr == null && cheque == null && ref == null
                        && payer == null && narration == null) {
                    run.skipped++;
                    run.warn(where + " is blank, skipped");
                    continue;
                }
                Direction direction = r.direction();
                BigDecimal rawAmount = r.amount();
                if (rawAmount != null && rawAmount.signum() < 0 && direction == Direction.UNKNOWN) {
                    // A signed amount without a direction: a negative one is money going out.
                    direction = Direction.DEBIT;
                    rawAmount = rawAmount.abs();
                }
                BigDecimal amount = checkAmount(rawAmount, where);
                if (r.date() == null) throw new ImportValidationException(where + ": date is missing");
                String currency = currency(r.currency(), where, run);
                PaymentSource source = source(r.sourceType(), where);
                boolean reversal = r.entryDescription() != null
                        && r.entryDescription().trim().toUpperCase(Locale.ROOT).equals("REVERSAL");
                boolean returnEntry = r.returnEntry() || reversal;
                boolean manualEntry = source == PaymentSource.CHECK_OCR && "true".equals(r.attributes().get("ocr.manual_entry"));
                boolean proposable = !manualEntry && !returnEntry && direction != Direction.DEBIT;
                // A page whose amount could not be read has no row level key, so it is always imported.
                List<String> keys = manualEntry ? List.of() : keys(proposable, source, amount, r.date(), utr, cheque, ref);
                String dup = null;
                for (String k : keys) {
                    if (existing.contains(k) || seen.contains(k)) {
                        dup = k;
                        break;
                    }
                }
                if (dup != null) {
                    run.skipped++;
                    run.warn(where + ": duplicate of an existing payment (" + describe(dup) + "), skipped");
                    continue;
                }
                seen.addAll(keys);
                batch.add(new Object[] {source.name(), amount, currency, r.date(), ref, utr, cheque, narration, payer,
                        (proposable ? PaymentStatus.NEW : PaymentStatus.UNMATCHED).name(), returnEntry, proposable,
                        run.importFileId, ocrJson(r.attributes()), sourcePage(r.attributes()), manualEntry,
                        micr(r.attributes())});
                run.imported++;
            }
            jdbc.batchUpdate("INSERT INTO payment(source, amount, currency, date, reference, utr, cheque_no, narration, "
                    + "payer, status, return_entry, proposable, import_file_id, ocr_confidence, source_page, needs_manual_entry, micr) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)", batch);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONF = "ocr.confidence.";
    private static final String LOW = "ocr.low.";

    /** Builds {"confidence": {field: 0..1}, "low": [fields]} from the OCR attributes, or null for non OCR rows. */
    static String ocrJson(Map<String, String> attrs) {
        Map<String, Double> confidence = new TreeMap<>();
        List<String> low = new ArrayList<>();
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            String k = e.getKey();
            if (k.startsWith(CONF)) {
                try {
                    confidence.put(k.substring(CONF.length()), Double.valueOf(e.getValue()));
                } catch (NumberFormatException ignored) {
                    // an unreadable value is dropped, the other facts are kept
                }
            } else if (k.startsWith(LOW) && "true".equals(e.getValue())) {
                low.add(k.substring(LOW.length()));
            }
        }
        if (confidence.isEmpty() && low.isEmpty()) return null;
        Collections.sort(low);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("confidence", confidence);
        out.put("low", low);
        try {
            return JSON.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Integer sourcePage(Map<String, String> attrs) {
        String v = attrs.get("ocr.page");
        if (v == null) return null;
        try {
            int p = Integer.parseInt(v.trim());
            return p > 0 ? p : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The MICR line an OCR plugin read, trimmed and bounded to the payment.micr column. */
    private static String micr(Map<String, String> attrs) {
        String v = attrs.get("ocr.micr");
        if (v == null) return null;
        String t = v.trim();
        if (t.isEmpty()) return null;
        return t.length() > 100 ? t.substring(0, 100) : t;
    }

    private static String describe(String key) {
        String[] p = key.substring(1).split("\\|", 2);
        return switch (p[0]) {
            case "U" -> "utr " + p[1];
            case "C" -> "cheque " + p[1].replace('|', ' ');
            default -> "trace " + p[1].replace('|', ' ');
        };
    }

    private static String norm(BigDecimal amount) {
        return amount.signum() == 0 ? "0" : amount.stripTrailingZeros().toPlainString();
    }

    /** Keys start with P or N: a payment is only compared with payments on the same proposable side. */
    private static List<String> keys(boolean proposable, PaymentSource source, BigDecimal amount, LocalDate date, String utr,
                                     String cheque, String ref) {
        String side = proposable ? "P" : "N";
        List<String> keys = new ArrayList<>(3);
        if (utr != null) keys.add(side + "U|" + utr);
        if (cheque != null) keys.add(side + "C|" + cheque + "|" + norm(amount) + "|" + date);
        if (source == PaymentSource.ACH && ref != null) keys.add(side + "A|" + ref + "|" + norm(amount) + "|" + date);
        return keys;
    }

    private static String side(boolean proposable) {
        return proposable ? "P" : "N";
    }

    private Set<String> existingPaymentKeys(List<PaymentRecord> chunk) {
        Set<String> utrs = new HashSet<>();
        Set<String> cheques = new HashSet<>();
        Set<String> refs = new HashSet<>();
        for (PaymentRecord r : chunk) {
            if (r.utr() != null && !r.utr().isBlank()) utrs.add(r.utr().trim());
            if (r.chequeNo() != null && !r.chequeNo().isBlank()) cheques.add(r.chequeNo().trim());
            if (r.reference() != null && !r.reference().isBlank()) refs.add(r.reference().trim());
        }
        Set<String> out = new HashSet<>();
        if (!utrs.isEmpty()) {
            named.query("SELECT utr, proposable FROM payment WHERE utr IN (:v)", new MapSqlParameterSource("v", utrs),
                    rs -> { out.add(side(rs.getBoolean(2)) + "U|" + rs.getString(1)); });
        }
        if (!cheques.isEmpty()) {
            named.query("SELECT cheque_no, amount, date, proposable FROM payment WHERE cheque_no IN (:v)",
                    new MapSqlParameterSource("v", cheques), rs -> {
                        out.add(side(rs.getBoolean(4)) + "C|" + rs.getString(1) + "|" + norm(rs.getBigDecimal(2)) + "|" + rs.getObject(3, LocalDate.class));
                    });
        }
        if (!refs.isEmpty()) {
            named.query("SELECT reference, amount, date, proposable FROM payment WHERE source = 'ACH' AND reference IN (:v)",
                    new MapSqlParameterSource("v", refs), rs -> {
                        out.add(side(rs.getBoolean(4)) + "A|" + rs.getString(1) + "|" + norm(rs.getBigDecimal(2)) + "|" + rs.getObject(3, LocalDate.class));
                    });
        }
        return out;
    }

    // ---- shared checks

    private static PaymentSource source(String type, String where) {
        if (type == null || type.isBlank()) return PaymentSource.STATEMENT;
        return switch (type.trim().toUpperCase(Locale.ROOT)) {
            case "ACH" -> PaymentSource.ACH;
            case "STATEMENT" -> PaymentSource.STATEMENT;
            case "CHECK", "CHECK_OCR" -> PaymentSource.CHECK_OCR;
            default -> throw new ImportValidationException(where + ": unknown sourceType '" + type + "'");
        };
    }

    private static BigDecimal checkAmount(BigDecimal amount, String where) {
        if (amount == null) throw new ImportValidationException(where + ": amount is missing");
        if (amount.signum() < 0) throw new ImportValidationException(where + ": amount " + amount.toPlainString() + " is negative");
        BigDecimal stripped = amount.signum() == 0 ? BigDecimal.ZERO : amount.stripTrailingZeros();
        if (stripped.scale() > 4) {
            throw new ImportValidationException(where + ": amount " + amount.toPlainString()
                    + " has more than 4 decimal places");
        }
        if (stripped.precision() - stripped.scale() > MAX_INTEGER_DIGITS) {
            throw new ImportValidationException(where + ": amount " + amount.toPlainString() + " is too large");
        }
        return amount.scale() > 4 ? amount.setScale(4) : amount;
    }

    private String currency(String raw, String where, Run run) {
        String c = raw == null || raw.isBlank() ? run.defaultCurrency : raw.trim().toUpperCase(Locale.ROOT);
        if (!run.enabled.contains(c)) {
            throw new ImportValidationException(where + ": currency " + c + " is not enabled (enabled: " + run.enabled + ")");
        }
        return c;
    }

    /** Trims. Returns null for blank. Fails when the value would not fit its column. */
    private static String text(String v, int max, String where, String field) {
        if (v == null) return null;
        String t = v.trim();
        if (t.isEmpty()) return null;
        if (t.length() > max) throw new ImportValidationException(where + ": " + field + " is longer than " + max + " characters");
        return t;
    }
}
