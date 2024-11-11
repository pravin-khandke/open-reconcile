package com.openreconcile.ingest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses a NACHA (ACH) file of fixed 94 character records (types 1, 5, 6, 7, 8 and 9) into entries.
 *
 * <p>Every problem raises {@link ImportParseException} carrying the 1-based file line number. Nothing is
 * skipped silently. Allowed after the file control record: blank lines and the all-9 padding lines that
 * fill the last block to a multiple of 10 lines. Control records are verified against the entries: batch
 * entry/addenda count, entry hash, total debit and total credit, then the file's block count, batch
 * count, entry/addenda count, entry hash and totals. The entry hash is the sum of the 8-digit receiving
 * DFI identification fields, keeping the rightmost 10 digits. In a mismatch message "expected" is the
 * value computed from the records and "actual" is the value printed on the control record.
 *
 * <p>Two-digit years (file creation date, effective entry date) have no century on the wire. The file
 * creation date is resolved first with a fixed pivot: 00 to 69 means 2000 to 2069, 70 to 99 means 1970
 * to 1999. The effective entry date then takes the century (1900, 2000 or 2100) that puts it nearest to
 * the file creation date. So creation 991231 with effective 000102 gives 2000-01-02, and creation 241114
 * with effective 241115 gives 2024-11-15. The settlement date (Julian day of year, often blank) takes
 * the year, within one year of the effective date, that lands nearest to the effective date.
 *
 * <p>An entry is a return when it has a type 99 (return) addenda, and then carries its reason code
 * such as R01. Type 98 (notification of change) addenda do not make a return.
 */
public final class NachaParser {
    private static final int RECORD_LENGTH = 94;
    private static final long HASH_MOD = 10_000_000_000L;

    private NachaParser() {}

    public static List<NachaEntry> parse(InputStream in) {
        return new Run().run(in);
    }

    private static final class Batch {
        int number;
        int headerRow;
        LocalDate effective;
        LocalDate settlement;
        String company;
        String description;
        long count;
        long hash;
        long debit;
        long credit;
    }

    private static final class Pending {
        String code;
        long cents;
        String name;
        String id;
        String trace;
        boolean addendaIndicator;
        boolean isReturn;
        String returnReason;
        final List<String> info = new ArrayList<>();
        Batch batch;
    }

    private static final class Run {
        final List<NachaEntry> entries = new ArrayList<>();
        boolean headerSeen;
        boolean controlSeen;
        LocalDate created;
        Batch batch;
        Pending pending;
        long batches;
        long records;
        long fileCount;
        long fileHash;
        long fileDebit;
        long fileCredit;
        int row;

        List<NachaEntry> run(InputStream in) {
            boolean any = false;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    row++;
                    if (line.strip().isEmpty()) {
                        if (!controlSeen && any) fail("blank line inside the file");
                        continue;
                    }
                    any = true;
                    handle(line);
                }
            } catch (IOException e) {
                throw new ImportParseException("could not read the file: " + e.getMessage(), 0, null, e);
            }
            if (!any) throw new ImportParseException("the file is empty");
            if (!controlSeen) {
                throw new ImportParseException("file has no file control (type 9) record, it may be truncated");
            }
            return entries;
        }

        void handle(String line) {
            if (line.length() != RECORD_LENGTH) {
                fail("record must be exactly " + RECORD_LENGTH + " characters, found " + line.length());
            }
            if (controlSeen) {
                if (line.chars().allMatch(c -> c == '9')) return; // padding to a multiple of 10 lines
                fail("unexpected content after file control, only blank or all-9 padding lines may follow");
            }
            char type = line.charAt(0);
            if ("156789".indexOf(type) < 0 || type == ' ') {
                fail("unknown record type '" + type + "', expected 1, 5, 6, 7, 8 or 9");
            }
            if (!headerSeen && type != '1') fail("file must start with a file header (type 1) record");
            records++;
            switch (type) {
                case '1' -> fileHeader(line);
                case '5' -> batchHeader(line);
                case '6' -> entryDetail(line);
                case '7' -> addenda(line);
                case '8' -> batchControl(line);
                default -> fileControl(line);
            }
        }

        void fileHeader(String line) {
            if (headerSeen) fail("a second file header (type 1) record was found");
            headerSeen = true;
            int yy = (int) digits(line, 24, 25, "file creation date");
            int month = (int) digits(line, 26, 27, "file creation date");
            int day = (int) digits(line, 28, 29, "file creation date");
            try {
                created = LocalDate.of(yy < 70 ? 2000 + yy : 1900 + yy, month, day);
            } catch (DateTimeException e) {
                throw new ImportParseException("invalid file creation date '" + line.substring(23, 29) + "'", row,
                        "file creation date");
            }
        }

        void batchHeader(String line) {
            if (batch != null) fail("batch " + batch.number + " is not closed by a batch control (type 8) record");
            Batch b = new Batch();
            b.headerRow = row;
            b.number = (int) digits(line, 88, 94, "batch number");
            b.company = line.substring(4, 20).strip();
            b.description = line.substring(53, 63).strip();
            b.effective = nearestDate(line, 70, "effective entry date", created, new int[] {1900, 2000, 2100});
            String julian = line.substring(75, 78).strip();
            if (!julian.isEmpty()) {
                int day = (int) digits(line, 76, 78, "settlement date");
                b.settlement = settlement(day, b.effective);
            }
            batch = b;
            batches++;
        }

        void entryDetail(String line) {
            if (batch == null) fail("entry detail (type 6) record outside a batch");
            flushPending();
            Pending p = new Pending();
            p.batch = batch;
            p.code = line.substring(1, 3);
            boolean credit = NachaEntry.CREDIT_CODES.contains(p.code);
            if (!credit && !NachaEntry.DEBIT_CODES.contains(p.code)) {
                throw new ImportParseException("unknown transaction code '" + p.code + "'", row, "transaction code");
            }
            long dfi = digits(line, 4, 11, "receiving DFI identification");
            p.cents = digits(line, 30, 39, "amount");
            p.id = line.substring(39, 54).strip();
            p.name = line.substring(54, 76).strip();
            char indicator = line.charAt(78);
            if (indicator != '0' && indicator != '1') {
                throw new ImportParseException("addenda record indicator must be 0 or 1, found '" + indicator + "'",
                        row, "addenda record indicator");
            }
            p.addendaIndicator = indicator == '1';
            p.trace = line.substring(79, 94).strip();
            batch.count++;
            batch.hash += dfi;
            if (credit) batch.credit += p.cents; else batch.debit += p.cents;
            pending = p;
        }

        void addenda(String line) {
            if (batch == null) fail("addenda (type 7) record outside a batch");
            if (pending == null) fail("addenda (type 7) record does not follow an entry detail record");
            if (!pending.addendaIndicator) {
                fail("addenda record follows an entry whose addenda indicator is 0");
            }
            String type = line.substring(1, 3);
            switch (type) {
                case "05" -> {
                    String text = line.substring(3, 83).strip();
                    if (!text.isEmpty()) pending.info.add(text);
                }
                case "99" -> {
                    String reason = line.substring(3, 6).strip();
                    if (reason.isEmpty()) {
                        throw new ImportParseException("return addenda has no reason code", row, "return reason code");
                    }
                    pending.isReturn = true;
                    pending.returnReason = reason;
                }
                case "98", "02" -> { /* notification of change and POS terminal data carry no payment text */ }
                default -> fail("unsupported addenda type code '" + type + "'");
            }
            batch.count++;
        }

        void flushPending() {
            Pending p = pending;
            if (p == null) return;
            pending = null;
            Batch b = p.batch;
            entries.add(new NachaEntry(p.code, BigDecimal.valueOf(p.cents, 2), p.name, p.id, p.trace, b.effective,
                    p.isReturn, p.returnReason, b.company, b.description,
                    p.info.isEmpty() ? null : String.join(" ", p.info), b.settlement));
        }

        void batchControl(String line) {
            if (batch == null) fail("batch control (type 8) record without a batch header");
            flushPending();
            Batch b = batch;
            String who = "Batch " + b.number + " control";
            long number = digits(line, 88, 94, "batch number");
            if (number != b.number) {
                fail(who + ": batch number " + number + " does not match batch header number " + b.number);
            }
            compare(who, "entry/addenda count", b.count, digits(line, 5, 10, "entry/addenda count"));
            compareHash(who, b.hash, digits(line, 11, 20, "entry hash"));
            compareMoney(who, "total debit", b.debit, digits(line, 21, 32, "total debit"));
            compareMoney(who, "total credit", b.credit, digits(line, 33, 44, "total credit"));
            fileCount += b.count;
            fileHash += b.hash;
            fileDebit += b.debit;
            fileCredit += b.credit;
            batch = null;
        }

        void fileControl(String line) {
            if (batch != null) fail("batch " + batch.number + " is not closed by a batch control (type 8) record");
            controlSeen = true;
            String who = "File control";
            compare(who, "batch count", batches, digits(line, 2, 7, "batch count"));
            compare(who, "block count", (records + 9) / 10, digits(line, 8, 13, "block count"));
            compare(who, "entry/addenda count", fileCount, digits(line, 14, 21, "entry/addenda count"));
            compareHash(who, fileHash, digits(line, 22, 31, "entry hash"));
            compareMoney(who, "total debit", fileDebit, digits(line, 32, 43, "total debit"));
            compareMoney(who, "total credit", fileCredit, digits(line, 44, 55, "total credit"));
        }

        void compare(String who, String what, long expected, long actual) {
            if (expected != actual) fail(who + ": " + what + " expected " + expected + ", actual " + actual);
        }

        void compareHash(String who, long sum, long actual) {
            long expected = sum % HASH_MOD;
            if (expected != actual) {
                fail(who + ": entry hash expected " + String.format("%010d", expected) + ", actual "
                        + String.format("%010d", actual));
            }
        }

        void compareMoney(String who, String what, long expected, long actual) {
            if (expected != actual) {
                fail(who + ": " + what + " expected " + BigDecimal.valueOf(expected, 2).toPlainString()
                        + ", actual " + BigDecimal.valueOf(actual, 2).toPlainString());
            }
        }

        /** Digits at 1-based inclusive positions from..to, or an error naming the line and column. */
        long digits(String line, int from, int to, String column) {
            String s = line.substring(from - 1, to);
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                    throw new ImportParseException("expected digits but found '" + s + "'", row, column);
                }
            }
            return Long.parseLong(s);
        }

        /** yyMMdd at 1-based position from, century chosen to be nearest to the reference date. */
        LocalDate nearestDate(String line, int from, String column, LocalDate ref, int[] centuries) {
            int yy = (int) digits(line, from, from + 1, column);
            int month = (int) digits(line, from + 2, from + 3, column);
            int day = (int) digits(line, from + 4, from + 5, column);
            LocalDate best = null;
            for (int c : centuries) {
                try {
                    LocalDate d = LocalDate.of(c + yy, month, day);
                    if (best == null || days(d, ref) < days(best, ref)) best = d;
                } catch (DateTimeException ignored) {
                    // this century has no such date, e.g. 29 Feb in 1900
                }
            }
            if (best == null) {
                throw new ImportParseException("invalid date '" + line.substring(from - 1, from + 5) + "'", row, column);
            }
            return best;
        }

        long days(LocalDate a, LocalDate b) {
            return Math.abs(ChronoUnit.DAYS.between(a, b));
        }

        LocalDate settlement(int dayOfYear, LocalDate effective) {
            LocalDate best = null;
            for (int y = effective.getYear() - 1; y <= effective.getYear() + 1; y++) {
                if (dayOfYear < 1 || dayOfYear > LocalDate.ofYearDay(y, 1).lengthOfYear()) continue;
                LocalDate d = LocalDate.ofYearDay(y, dayOfYear);
                if (best == null || days(d, effective) < days(best, effective)) best = d;
            }
            if (best == null) {
                throw new ImportParseException("invalid Julian day " + dayOfYear, row, "settlement date");
            }
            return best;
        }

        void fail(String message) {
            throw new ImportParseException(message, row, null);
        }
    }
}
