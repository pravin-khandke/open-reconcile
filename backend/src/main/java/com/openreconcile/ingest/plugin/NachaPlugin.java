package com.openreconcile.ingest.plugin;

import com.openreconcile.ingest.ImportParseException;
import com.openreconcile.ingest.NachaEntry;
import com.openreconcile.ingest.NachaParser;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Built-in plugin for NACHA (ACH) files. Wraps {@link NachaParser}. */
@Component
public class NachaPlugin implements FileTypePlugin {
    static final String ID = "nacha";
    private static final int RECORD_LENGTH = 94;

    @Override public String id() { return ID; }
    @Override public String name() { return "NACHA (ACH) file"; }
    @Override public String version() { return "1.0.0"; }
    @Override public List<String> fileTypes() { return List.of(".ach", ".nacha"); }

    @Override
    public boolean supports(FileSample sample) {
        String name = sample.filename().toLowerCase(Locale.ROOT);
        if (name.endsWith(".ach") || name.endsWith(".nacha")) return true;
        byte[] b = sample.firstBytes();
        if (b.length < RECORD_LENGTH || b[0] != '1' || b[1] != '0' || b[2] != '1') return false;
        int end = 0;
        while (end < b.length && b[end] != '\n' && b[end] != '\r') end++;
        // A newline must end the first record exactly at 94 characters. With no newline in the sample,
        // the sample must be exactly one record long.
        return end == RECORD_LENGTH;
    }

    @Override
    public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
        String currency = ctx.option("currency");
        if (currency == null || currency.isBlank()) currency = "USD";
        List<NachaEntry> entries;
        try {
            entries = NachaParser.parse(in);
        } catch (ImportParseException e) {
            throw new ParseException(e.getMessage(), e.getRow(), e);
        }
        List<PaymentRecord> out = new ArrayList<>();
        for (NachaEntry e : entries) {
            String narration = join(e.companyName(), e.companyEntryDescription(), e.addendaInfo());
            Direction direction = e.isCredit() ? Direction.CREDIT : e.isDebit() ? Direction.DEBIT : Direction.UNKNOWN;
            out.add(new PaymentRecord(e.amount(), currency, e.effectiveDate(), e.traceNumber(), null, null,
                    narration, e.individualName(), direction, e.isReturn(), e.companyEntryDescription(), "ACH"));
        }
        return ParseResult.ofPayments(out);
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(p.trim());
        }
        return sb.toString();
    }
}
