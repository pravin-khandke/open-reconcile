package com.openreconcile.ingest.ocr;

import com.openreconcile.ingest.ImportParseException;
import com.openreconcile.ingest.NumberDateParsing;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Reads the payer, amount, date, check number and MICR line from the OCR result of one check. It never
 * throws for bad input and never guesses: a field it cannot read with certainty is left out and flagged.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li><b>Amount.</b> A number with a currency marker ({@code $}, {@code USD}, {@code US$}, {@code INR},
 *       {@code Rs}, {@code Rs.}, {@code ₹}, or a trailing {@code /-}) is the courtesy box amount. A number
 *       without a marker counts only when it has two decimals ({@code 1,250.00}). A plain integer such as the
 *       check number is never an amount. Western and Indian digit grouping are both read through
 *       {@link NumberDateParsing#parseAmount}. Numbers on the MICR line are ignored, and so is anything that
 *       looks like a date (28.09.2025 is a date, not an amount). When marked numbers exist
 *       they win over unmarked ones. When two different values still compete, the one whose confidence is at
 *       least {@value #SIMILAR} higher is taken, otherwise the amount is not guessed: it is left out and
 *       flagged. Taking the largest number would be a guess, so size is never used as a tie break.
 *   <li><b>Date.</b> ISO {@code 2025-09-28}, {@code 28 Sep 2025}, {@code 28th September 2025},
 *       {@code Sep 28, 2025} and numeric {@code dd/mm/yyyy} or {@code mm/dd/yyyy} (separators {@code /},
 *       {@code .} and {@code -}). When the first number is above 12 it is the day, when the second is above 12
 *       it is the month. Otherwise the day comes first for currency {@code INR} and the month first for every
 *       other currency. When both numbers are at most 12 and differ (05/06/2025) the order is only a
 *       convention, so the date is kept but flagged with the warning "day and month order assumed". Equal
 *       numbers (05/05/2025) are not ambiguous. A two digit year means 20yy. A date that does not exist (31/02/2025, 13/13/2025) is
 *       not tried the other way round, the date is left out and flagged. Two different valid dates are
 *       decided like two amounts.
 *   <li><b>Check number.</b> After {@code Check No}, {@code Cheque No}, {@code Chq No} or {@code Check #}, or
 *       after a bare {@code No.} in the top right of the page, or else the check number field of the MICR
 *       line. When the printed number and the MICR number differ, the printed one is kept and flagged.
 *   <li><b>MICR line.</b> The lowest line in the lower half of the page made mostly of digits (ten or more).
 *       US layout: a 9 digit routing number first (the ABA checksum with weights 3, 7, 1 is checked and a
 *       failure is flagged), then the account number, then the check number. Indian layout: a 6 digit cheque
 *       number, the 9 digit MICR code (city 3, bank 3, branch 3) and a 6 digit transaction code. The
 *       delimiters (the transit, on-us and amount symbols of E-13B) are read as punctuation or noise and are
 *       treated as separators. <b>Tesseract only approximates the E-13B font</b> (its models are not trained
 *       on it), so a digit can be wrong even when the checksum holds. A human must always review the MICR
 *       result.
 *   <li><b>Payer.</b> The first one to three text lines in the top left block (left of the page middle and
 *       above the middle of the page height) before the first line that looks like an address (street word,
 *       a postal code, a leading house number) or a label (Pay, Memo, Date and similar), joined with a space.
 * </ul>
 *
 * <p>Confidence of a number or date is the lowest confidence among the digit words it is made of. Confidence
 * of the payer is the mean over its lines, of the MICR line the mean over its digit words.
 */
@Component
public class CheckExtractor {
    /** Two competing values closer than this in confidence count as "similar" and are not guessed. */
    static final double SIMILAR = 0.15;
    private static final int MAX_AMOUNT_INTEGER_DIGITS = 12;

    private static final Pattern AMOUNT = Pattern.compile(
            "(?<![\\w.,])((?:US\\$|USD|INR|Rs\\.?|₹|\\$)\\s*)?(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+\\.\\d{1,2}|\\d+)"
                    + "(\\s*/-)?(?!\\d|\\.\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ISO_DATE = Pattern.compile("(?<![\\d/.\\-])(\\d{4})-(\\d{1,2})-(\\d{1,2})(?![\\d])");
    private static final Pattern DAY_MONTH_NAME = Pattern.compile(
            "(?<![\\d])(\\d{1,2})(?:st|nd|rd|th)?\\s*(?:of\\s+)?([A-Za-z]{3,9})\\.?,?\\s+(\\d{4}|\\d{2})(?![\\d])");
    private static final Pattern MONTH_NAME_DAY = Pattern.compile(
            "(?<![A-Za-z])([A-Za-z]{3,9})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4}|\\d{2})(?![\\d])");
    private static final Pattern NUMERIC_DATE = Pattern.compile(
            "(?<![\\d/.\\-])(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})(?![\\d])");
    private static final Pattern LABELLED_NUMBER = Pattern.compile(
            "(?i)\\b(?:che(?:que|ck)|chq|cheq)\\.?\\s*(?:no\\.?|number|num|#)\\s*[:.\\-]?\\s*(\\d{3,10})(?!\\d)");
    private static final Pattern BARE_NO = Pattern.compile("(?i)(?<![A-Za-z])(?:no|number)\\.?\\s*[:#.]?\\s*(\\d{3,10})(?!\\d)");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)^\\d+[\\s,/-]+\\S.*|.*\\b\\d{5,6}\\b.*|.*\\b(street|st|road|rd|avenue|ave|blvd|lane|ln|drive|dr|nagar|marg|plot|"
                    + "floor|suite|ste|po box|p\\.o\\.|apt|sector|colony)\\b.*");
    private static final Pattern LABEL = Pattern.compile(
            "(?i)^(pay|pay to|memo|for|date|dollars|rupees|order of|no\\b|check|cheque|chq|bank|authorized|signature|void|ifsc|a/c).*");

    private static final Map<String, Integer> MONTHS = new LinkedHashMap<>();

    static {
        String[] names = {"january", "february", "march", "april", "may", "june", "july", "august", "september", "october",
                "november", "december"};
        for (int i = 0; i < names.length; i++) MONTHS.put(names[i], i + 1);
    }

    private record Found<T>(T value, double confidence, boolean marked, boolean assumed) {
        Found(T value, double confidence, boolean marked) {
            this(value, confidence, marked, false);
        }
    }

    private record MicrLine(String text, double confidence, List<TextLine> lines) {}

    private record MicrParts(String micr, String chequeNo, boolean flagged) {}

    public CheckFields extract(OcrResult r, ExtractionHints hints) {
        List<String> warnings = new ArrayList<>();
        List<OcrWord> words = r == null ? List.of() : r.words();
        List<TextLine> lines = OcrResult.lines(words);
        int maxRight = words.stream().mapToInt(w -> w.x() + w.w()).max().orElse(0);
        int maxBottom = words.stream().mapToInt(w -> w.y() + w.h()).max().orElse(0);

        MicrLine micrLine = findMicrLine(lines, maxBottom);
        List<TextLine> body = new ArrayList<>(lines);
        if (micrLine != null) body.removeAll(micrLine.lines());

        Map<String, Double> conf = new LinkedHashMap<>();
        Set<String> low = new LinkedHashSet<>();
        double threshold = hints.lowConfidenceThreshold();

        // amount
        Found<BigDecimal> amount = pickAmount(body, warnings);
        // date
        Found<LocalDate> date = pickDate(body, hints, warnings);
        // MICR and check number
        MicrParts micr = micrLine == null ? null : parseMicr(micrLine.text(), warnings);
        Found<String> printed = findPrintedNumber(body, maxRight, maxBottom);
        String chequeNo = null;
        double chequeConf = 0;
        boolean chequeFlag = false;
        if (printed != null) {
            chequeNo = printed.value();
            chequeConf = printed.confidence();
        }
        if (micr != null && micr.chequeNo() != null) {
            if (chequeNo == null) {
                chequeNo = micr.chequeNo();
                chequeConf = micrLine.confidence();
            } else if (!chequeNo.equals(micr.chequeNo())) {
                chequeFlag = true;
                warnings.add("the printed check number " + chequeNo + " differs from the MICR check number " + micr.chequeNo());
            } else {
                chequeConf = Math.max(chequeConf, micrLine.confidence());
            }
        }
        // payer
        Found<String> payer = findPayer(lines, maxRight, maxBottom);

        put(conf, low, "payer", payer == null ? null : payer.confidence(), threshold, false);
        put(conf, low, "amount", amount == null ? null : amount.confidence(), threshold, false);
        boolean dateAssumed = date != null && date.assumed();
        if (dateAssumed) warnings.add("day and month order assumed");
        put(conf, low, "date", date == null ? null : date.confidence(), threshold, dateAssumed);
        put(conf, low, "chequeNo", chequeNo == null ? null : chequeConf, threshold, chequeFlag);
        put(conf, low, "micr", micr == null ? null : micrLine.confidence(), threshold, micr != null && micr.flagged());
        return new CheckFields(payer == null ? null : payer.value(), amount == null ? null : amount.value(),
                date == null ? null : date.value(), chequeNo, micr == null ? null : micr.micr(), conf, low, warnings);
    }

    private static void put(Map<String, Double> conf, Set<String> low, String field, Double c, double threshold,
                            boolean flagged) {
        if (c == null) {
            low.add(field);   // missing
            return;
        }
        conf.put(field, c);
        if (c < threshold || flagged) low.add(field);
    }

    // ---- amount

    private Found<BigDecimal> pickAmount(List<TextLine> lines, List<String> warnings) {
        List<Found<BigDecimal>> found = new ArrayList<>();
        for (TextLine line : lines) {
            Offsets o = new Offsets(line);
            Matcher m = AMOUNT.matcher(maskDates(o.text));
            while (m.find()) {
                boolean marked = m.group(1) != null || m.group(3) != null;
                String number = m.group(2);
                if (!marked && !number.contains(".")) continue;   // a bare integer is a check number, not an amount
                BigDecimal v;
                try {
                    v = NumberDateParsing.parseAmount(number);
                } catch (ImportParseException e) {
                    continue;
                }
                if (v.signum() <= 0 || v.precision() - v.scale() > MAX_AMOUNT_INTEGER_DIGITS) continue;
                found.add(new Found<>(v, o.confidence(m.start(2), m.end(2)), marked));
            }
        }
        boolean anyMarked = found.stream().anyMatch(Found::marked);
        List<Found<BigDecimal>> pool = new ArrayList<>();
        for (Found<BigDecimal> f : found) {
            if (!anyMarked || f.marked()) pool.add(f);
        }
        return pickDistinct(pool, v -> v.stripTrailingZeros().toPlainString(), "amounts", warnings);
    }

    /** Replaces every date looking span with spaces (same length), so 28.09.2025 is never read as 28.09. */
    private static String maskDates(String text) {
        char[] chars = text.toCharArray();
        for (Pattern p : new Pattern[] {ISO_DATE, DAY_MONTH_NAME, MONTH_NAME_DAY, NUMERIC_DATE}) {
            Matcher m = p.matcher(text);
            while (m.find()) {
                if (p == DAY_MONTH_NAME || p == MONTH_NAME_DAY) {
                    Integer month = monthOf(m.group(p == DAY_MONTH_NAME ? 2 : 1));
                    if (month == null) continue;
                }
                for (int i = m.start(); i < m.end(); i++) chars[i] = ' ';
            }
        }
        return new String(chars);
    }

    /**
     * One value (the same value seen twice counts once, with its best confidence), or the clearly most certain
     * of several, or null with a warning when several compete with similar confidence.
     */
    private static <T> Found<T> pickDistinct(List<Found<T>> found, Function<T, Object> key, String what,
                                             List<String> warnings) {
        List<Found<T>> distinct = new ArrayList<>();
        for (Found<T> f : found) {
            Found<T> same = null;
            for (Found<T> d : distinct) {
                if (key.apply(d.value()).equals(key.apply(f.value()))) same = d;
            }
            if (same == null) {
                distinct.add(f);
            } else if (f.confidence() > same.confidence()) {
                distinct.set(distinct.indexOf(same), f);
            }
        }
        if (distinct.isEmpty()) return null;
        if (distinct.size() == 1) return distinct.get(0);
        distinct.sort((a, b) -> Double.compare(b.confidence(), a.confidence()));
        if (distinct.get(0).confidence() - distinct.get(1).confidence() >= SIMILAR) return distinct.get(0);
        StringBuilder sb = new StringBuilder("competing ").append(what).append(' ');
        for (int i = 0; i < distinct.size(); i++) {
            if (i > 0) sb.append(i == distinct.size() - 1 ? " and " : ", ");
            sb.append(display(distinct.get(i).value()));
        }
        warnings.add(sb.append(" with similar confidence, not guessed").toString());
        return null;
    }

    private static String display(Object v) {
        return v instanceof BigDecimal b ? b.toPlainString() : String.valueOf(v);
    }

    // ---- date

    private Found<LocalDate> pickDate(List<TextLine> lines, ExtractionHints hints, List<String> warnings) {
        boolean dayFirstDefault = "INR".equals(hints.currency());
        List<Found<LocalDate>> found = new ArrayList<>();
        for (TextLine line : lines) {
            Offsets o = new Offsets(line);
            Matcher m = ISO_DATE.matcher(o.text);
            while (m.find()) {
                add(found, o, m, 0, date(year(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
            }
            m = DAY_MONTH_NAME.matcher(o.text);
            while (m.find()) {
                Integer month = monthOf(m.group(2));
                if (month != null) add(found, o, m, 0, date(year(m.group(3)), month, Integer.parseInt(m.group(1))));
            }
            m = MONTH_NAME_DAY.matcher(o.text);
            while (m.find()) {
                Integer month = monthOf(m.group(1));
                if (month != null) add(found, o, m, 0, date(year(m.group(3)), month, Integer.parseInt(m.group(2))));
            }
            m = NUMERIC_DATE.matcher(o.text);
            while (m.find()) {
                int a = Integer.parseInt(m.group(1));
                int b = Integer.parseInt(m.group(2));
                boolean dayFirst = a > 12 || (b <= 12 && dayFirstDefault);
                boolean assumed = a <= 12 && b <= 12 && a != b;   // both orders are real dates, the currency decides
                LocalDate d = dayFirst ? date(year(m.group(3)), b, a) : date(year(m.group(3)), a, b);
                if (d != null) found.add(new Found<>(d, o.confidence(m.start(), m.end()), false, assumed));
            }
        }
        return pickDistinct(found, d -> d, "dates", warnings);
    }

    private static void add(List<Found<LocalDate>> found, Offsets o, Matcher m, int group, LocalDate d) {
        if (d != null) found.add(new Found<>(d, o.confidence(m.start(group), m.end(group)), false));
    }

    private static int year(String y) {
        int v = Integer.parseInt(y);
        return y.length() == 2 ? 2000 + v : v;
    }

    private static LocalDate date(int year, int month, int day) {
        if (year < 1900 || year > 2199) return null;
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static Integer monthOf(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        if (w.equals("sept")) return 9;
        if (w.length() < 3) return null;
        for (Map.Entry<String, Integer> e : MONTHS.entrySet()) {
            if (e.getKey().startsWith(w)) return e.getValue();
        }
        return null;
    }

    // ---- check number

    private Found<String> findPrintedNumber(List<TextLine> lines, int maxRight, int maxBottom) {
        List<Found<String>> found = new ArrayList<>();
        for (TextLine line : lines) {
            Offsets o = new Offsets(line);
            Matcher m = LABELLED_NUMBER.matcher(o.text);
            while (m.find()) found.add(new Found<>(m.group(1), o.confidence(m.start(1), m.end(1)), true));
        }
        if (found.isEmpty()) {
            for (TextLine line : lines) {
                if (line.centerX() <= maxRight / 2 || line.centerY() >= maxBottom * 0.4) continue;
                Offsets o = new Offsets(line);
                Matcher m = BARE_NO.matcher(o.text);
                while (m.find()) found.add(new Found<>(m.group(1), o.confidence(m.start(1), m.end(1)), false));
            }
        }
        if (found.isEmpty()) return null;
        // take the most certain reading, the first one in reading order on a tie
        Found<String> best = found.get(0);
        for (Found<String> f : found) {
            if (f.confidence() > best.confidence() + 1e-9) best = f;
        }
        return best;
    }

    // ---- MICR

    private static MicrLine findMicrLine(List<TextLine> lines, int maxBottom) {
        TextLine bottom = null;
        for (TextLine l : lines) {
            if (l.centerY() < maxBottom * 0.55) continue;
            if (!micrLike(l.text())) continue;
            if (bottom == null || l.centerY() >= bottom.centerY()) bottom = l;
        }
        if (bottom == null) return null;
        // the line may have been cut into pieces at the wide gaps around the E-13B symbols
        List<TextLine> parts = new ArrayList<>();
        for (TextLine l : lines) {
            if (Math.abs(l.centerY() - bottom.centerY()) <= Math.max(l.h(), bottom.h()) * 0.6) parts.add(l);
        }
        parts.sort((a, b) -> Integer.compare(a.x(), b.x()));
        StringBuilder sb = new StringBuilder();
        double sum = 0;
        int n = 0;
        for (TextLine l : parts) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(l.text());
            for (OcrWord w : l.words()) {
                if (w.text().chars().anyMatch(Character::isDigit)) {
                    sum += w.confidence();
                    n++;
                }
            }
        }
        return new MicrLine(sb.toString(), n == 0 ? 0 : sum / n, parts);
    }

    private static boolean micrLike(String text) {
        String t = fixDigits(text);
        long digits = t.chars().filter(Character::isDigit).count();
        long other = t.chars().filter(c -> !Character.isWhitespace(c)).count();
        return digits >= 10 && digits >= 0.6 * other;
    }

    /** Letters the engine often gives for digits in a mostly numeric token (O, D or @ for 0, l and I for 1). */
    private static String fixDigits(String text) {
        StringBuilder out = new StringBuilder();
        for (String token : text.split("\\s+")) {
            long digits = token.chars().filter(Character::isDigit).count();
            long letters = token.chars().filter(Character::isLetter).count();
            boolean numeric = digits > 0 && digits >= 3 * letters;
            if (out.length() > 0) out.append(' ');
            for (char c : token.toCharArray()) {
                if (numeric && (c == 'O' || c == 'o' || c == 'D' || c == '@')) out.append('0');
                else if (numeric && (c == 'l' || c == 'I')) out.append('1');
                else out.append(c);
            }
        }
        return out.toString();
    }

    private static MicrParts parseMicr(String text, List<String> warnings) {
        List<String> g = new ArrayList<>();
        Matcher m = DIGITS.matcher(fixDigits(text));
        while (m.find()) g.add(m.group());
        // Indian layout: cheque number (6), MICR code (9), transaction code (6)
        for (int i = 1; i + 1 < g.size(); i++) {
            if (g.get(i).length() == 9 && g.get(i - 1).length() == 6 && g.get(i + 1).length() == 6) {
                return new MicrParts(g.get(i - 1) + " " + g.get(i) + " " + g.get(i + 1), g.get(i - 1), false);
            }
        }
        // US layout: routing (9), account, check number
        if (!g.isEmpty() && g.get(0).length() == 9) {
            String routing = g.get(0);
            String micr = String.join(" ", g);
            String cheque = null;
            if (g.size() >= 3 && g.get(g.size() - 1).length() <= 9) cheque = g.get(g.size() - 1);
            boolean valid = validAba(routing);
            if (!valid) warnings.add("the MICR routing number " + routing + " fails the ABA checksum");
            if (g.size() < 3) warnings.add("the MICR line has no account or check number after the routing number");
            return new MicrParts(micr, cheque, !valid || g.size() < 3);
        }
        warnings.add("the MICR line was found but its layout is not recognised");
        return new MicrParts(String.join(" ", g), null, true);
    }

    /** The ABA routing number checksum: 3(d1+d4+d7) + 7(d2+d5+d8) + (d3+d6+d9) must be a multiple of 10. */
    static boolean validAba(String routing) {
        if (routing == null || routing.length() != 9 || !routing.chars().allMatch(Character::isDigit)) return false;
        int[] w = {3, 7, 1, 3, 7, 1, 3, 7, 1};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += (routing.charAt(i) - '0') * w[i];
        return sum % 10 == 0;
    }

    // ---- payer

    private Found<String> findPayer(List<TextLine> lines, int maxRight, int maxBottom) {
        List<TextLine> block = new ArrayList<>();
        for (TextLine l : lines) {
            if (l.x() < maxRight * 0.4 && l.centerY() < maxBottom * 0.45) block.add(l);
        }
        List<String> taken = new ArrayList<>();
        double sum = 0;
        for (TextLine l : block) {
            if (taken.size() == 3) break;
            String t = l.text().trim();
            if (t.chars().filter(Character::isLetter).count() < 2) {
                if (taken.isEmpty()) continue;
                break;
            }
            if (ADDRESS.matcher(t).matches() || LABEL.matcher(t).matches()) break;
            taken.add(t);
            sum += l.confidence();
        }
        if (taken.isEmpty()) return null;
        String name = String.join(" ", taken).replaceAll("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}.)]+$", "").replaceAll("\\s+", " ");
        if (name.isEmpty()) return null;
        return new Found<>(name, sum / taken.size(), false);
    }

    // ---- memo

    private static final Pattern MEMO = Pattern.compile("(?i)^(?:memo\\s*[:.\\-]?|(?:for|re)\\s*[:.\\-])\\s*(\\S.*)$");

    /**
     * The memo text: the first line that starts with {@code Memo}, or with {@code For:} or {@code Re:}, with
     * that label removed. Null when there is none.
     */
    public String memo(OcrResult r) {
        for (TextLine l : OcrResult.lines(r == null ? List.of() : r.words())) {
            Matcher m = MEMO.matcher(l.text().trim());
            if (m.matches()) return m.group(1).trim();
        }
        return null;
    }

    // ---- confidence of a text range

    /** A line's text with the character offset of each word, to map a regex match back to word confidences. */
    private static final class Offsets {
        final String text;
        final int[] start;
        final int[] end;
        final List<OcrWord> words;

        Offsets(TextLine line) {
            this.words = line.words();
            this.start = new int[words.size()];
            this.end = new int[words.size()];
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < words.size(); i++) {
                if (sb.length() > 0) sb.append(' ');
                start[i] = sb.length();
                sb.append(words.get(i).text());
                end[i] = sb.length();
            }
            this.text = sb.toString();
        }

        /** Lowest confidence among the digit words the range touches, else the mean of the words it touches. */
        double confidence(int from, int to) {
            double min = 1.0;
            boolean anyDigit = false;
            double sum = 0;
            int n = 0;
            for (int i = 0; i < words.size(); i++) {
                if (end[i] <= from || start[i] >= to) continue;
                OcrWord w = words.get(i);
                sum += w.confidence();
                n++;
                if (w.text().chars().anyMatch(Character::isDigit)) {
                    anyDigit = true;
                    min = Math.min(min, w.confidence());
                }
            }
            if (anyDigit) return min;
            return n == 0 ? 0.0 : sum / n;
        }
    }
}
