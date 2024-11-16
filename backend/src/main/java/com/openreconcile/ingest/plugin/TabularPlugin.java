package com.openreconcile.ingest.plugin;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.ingest.ImportParseException;
import com.openreconcile.ingest.NumberDateParsing;
import com.openreconcile.ingest.TabularParser;
import com.openreconcile.plugin.api.CustomerRecord;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.InvoiceRecord;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Built-in plugin for CSV, XLS and XLSX files. Wraps {@link TabularParser}. It needs the parse option
 * {@code inputProfileId}, which names the input profile that describes the columns.
 */
@Component
public class TabularPlugin implements FileTypePlugin {
    static final String ID = "tabular";

    private final InputProfileService profiles;
    private final SettingsService settings;

    public TabularPlugin(InputProfileService profiles, SettingsService settings) {
        this.profiles = profiles;
        this.settings = settings;
    }

    @Override public String id() { return ID; }
    @Override public String name() { return "Tabular file (CSV, XLS, XLSX)"; }
    @Override public String version() { return "1.0.0"; }
    @Override public List<String> fileTypes() { return List.of(".csv", ".xls", ".xlsx"); }

    @Override
    public boolean supports(FileSample sample) {
        String n = sample.filename().toLowerCase(Locale.ROOT);
        return n.endsWith(".csv") || n.endsWith(".xls") || n.endsWith(".xlsx");
    }

    @Override
    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        InputProfile profile = loadProfile(ctx);
        List<Map<CanonicalField, String>> rows;
        try {
            rows = TabularParser.parse(in, profile);
        } catch (ImportParseException e) {
            throw new ParseException(e.getMessage(), e.getRow(), e);
        }
        String fallbackCurrency = ctx.option("currency");
        if (fallbackCurrency == null || fallbackCurrency.isBlank()) {
            fallbackCurrency = settings.get(SettingKey.DEFAULT_CURRENCY);
        }
        int firstRow = profile.isHasHeader() ? 2 : 1;
        List<PaymentRecord> payments = new ArrayList<>();
        List<InvoiceRecord> invoices = new ArrayList<>();
        List<CustomerRecord> customers = new ArrayList<>();
        try {
            for (int i = 0; i < rows.size(); i++) {
                Map<CanonicalField, String> r = rows.get(i);
                if (r.values().stream().allMatch(v -> v == null || v.isBlank())) continue;
                int row = i + firstRow;
                switch (profile.getKind()) {
                    case BANK_STATEMENT -> payments.add(payment(r, profile, row, fallbackCurrency));
                    case INVOICES -> invoices.add(invoice(r, profile, row, fallbackCurrency));
                    case CUSTOMERS -> customers.add(new CustomerRecord(
                            text(r, CanonicalField.CUSTOMER_REF), text(r, CanonicalField.CUSTOMER_NAME)));
                }
            }
        } catch (ImportParseException e) {
            throw new ParseException(e.getMessage(), e.getRow(), e);
        }
        return new ParseResult(payments, invoices, customers, List.of());
    }

    private InputProfile loadProfile(ParseContext ctx) throws ParseException {
        String raw = ctx.option("inputProfileId");
        if (raw == null || raw.isBlank()) {
            throw new ParseException("The tabular plugin needs the option inputProfileId, the id of an input profile");
        }
        long id;
        try {
            id = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new ParseException("inputProfileId must be a number, got '" + raw + "'");
        }
        return profiles.findById(id)
                .orElseThrow(() -> new ParseException("Unknown input profile id " + id));
    }

    private static PaymentRecord payment(Map<CanonicalField, String> r, InputProfile p, int row, String fallbackCurrency) {
        BigDecimal amount = NumberDateParsing.parseAmount(r.get(CanonicalField.AMOUNT), row, "AMOUNT");
        LocalDate date = NumberDateParsing.parseDate(r.get(CanonicalField.DATE), p.getDateFormat(), row, "DATE");
        Direction direction = Direction.UNKNOWN;
        if (amount.signum() < 0) {
            direction = Direction.DEBIT;
            amount = amount.abs();
        }
        return new PaymentRecord(amount, currency(r, fallbackCurrency), date, null,
                text(r, CanonicalField.UTR), text(r, CanonicalField.CHEQUE_NO), text(r, CanonicalField.NARRATION),
                text(r, CanonicalField.PAYER), direction, false, null, "STATEMENT");
    }

    private static InvoiceRecord invoice(Map<CanonicalField, String> r, InputProfile p, int row, String fallbackCurrency) {
        BigDecimal amount = NumberDateParsing.parseAmount(r.get(CanonicalField.AMOUNT), row, "AMOUNT");
        LocalDate issue = NumberDateParsing.parseDate(r.get(CanonicalField.DATE), p.getDateFormat(), row, "DATE");
        String due = text(r, CanonicalField.DUE_DATE);
        LocalDate dueDate = due == null ? null : NumberDateParsing.parseDate(due, p.getDateFormat(), row, "DUE_DATE");
        return new InvoiceRecord(text(r, CanonicalField.INVOICE_NO), text(r, CanonicalField.CUSTOMER_REF), amount,
                currency(r, fallbackCurrency), issue, dueDate);
    }

    private static String currency(Map<CanonicalField, String> r, String fallback) {
        String c = text(r, CanonicalField.CURRENCY);
        return c != null ? c : fallback;
    }

    private static String text(Map<CanonicalField, String> r, CanonicalField f) {
        String v = r.get(f);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
