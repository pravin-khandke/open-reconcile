package com.openreconcile.ingest.ocr;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Rule tests for {@link CheckExtractor} on hand-built OCR results, so they do not depend on the engine. */
class CheckExtractorTest {
    private final CheckExtractor extractor = new CheckExtractor();
    private static final ExtractionHints USD = new ExtractionHints("USD", 0.70);
    private static final ExtractionHints INR = new ExtractionHints("INR", 0.70);

    private static final String US_MICR = ": 021000021 : 1234567890 5521";

    // ---- amount

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "$1,250.00|1250.00", "1,250.00|1250.00", "₹1,25,000.00|125000.00", "Rs. 1,25,000/-|125000",
            "INR 1,25,000.00|125000.00", "USD 1,250.00|1250.00", "$ 99.5|99.5", "Rs 4,500/-|4500"})
    void amount_formats_are_read(String text, String expected) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 450, text).build(), USD);
        assertThat(f.amount()).isEqualByComparingTo(new BigDecimal(expected));
        assertThat(f.fieldConfidence()).containsKey("amount");
        assertThat(f.lowConfidenceFields()).doesNotContain("amount");
    }

    @Test
    void a_bare_number_is_not_an_amount_and_the_amount_is_flagged_missing() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 100, "No. 5521")
                .line(100, 1000, US_MICR).build(), USD);
        assertThat(f.amount()).isNull();
        assertThat(f.fieldConfidence()).doesNotContainKey("amount");
        assertThat(f.lowConfidenceFields()).contains("amount");
        assertThat(f.isMissing("amount")).isTrue();
    }

    @Test
    void the_same_amount_twice_is_not_a_conflict() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 450, "$1,250.00")
                .line(100, 600, "1250.00").build(), USD);
        assertThat(f.amount()).isEqualByComparingTo("1250.00");
    }

    @Test
    void two_different_amounts_with_similar_confidence_are_not_guessed() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 450, "$1,250.00", 0.90)
                .line(1500, 650, "$1,520.00", 0.88).build(), USD);
        assertThat(f.amount()).isNull();
        assertThat(f.lowConfidenceFields()).contains("amount");
        assertThat(f.warnings()).anyMatch(w -> w.contains("1250") && w.contains("1520"));
    }

    @Test
    void two_different_amounts_where_one_is_clearly_more_certain_take_that_one() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 450, "$1,250.00", 0.96)
                .line(1500, 650, "$1,520.00", 0.60).build(), USD);
        assertThat(f.amount()).isEqualByComparingTo("1250.00");
    }

    @Test
    void an_amount_below_the_threshold_is_kept_but_flagged() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 450, "$1,250.00", 0.45).build(), USD);
        assertThat(f.amount()).isEqualByComparingTo("1250.00");
        assertThat(f.fieldConfidence().get("amount")).isEqualTo(0.45, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(f.lowConfidenceFields()).contains("amount");
        assertThat(f.isMissing("amount")).isFalse();
    }

    @Test
    void the_threshold_comes_from_the_hints() {
        var page = PageBuilder.page().usFrame().line(2000, 450, "$1,250.00", 0.80).build();
        assertThat(extractor.extract(page, new ExtractionHints("USD", 0.70)).lowConfidenceFields()).doesNotContain("amount");
        assertThat(extractor.extract(page, new ExtractionHints("USD", 0.90)).lowConfidenceFields()).contains("amount");
    }

    // ---- date

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2025-09-28|USD|2025-09-28", "28 Sep 2025|USD|2025-09-28", "Sep 28, 2025|USD|2025-09-28",
            "September 28, 2025|INR|2025-09-28", "28th September 2025|INR|2025-09-28",
            "28/09/2025|USD|2025-09-28", "09/28/2025|INR|2025-09-28",
            "28.09.25|INR|2025-09-28", "09-28-25|USD|2025-09-28"})
    void date_formats_and_day_month_order(String text, String currency, String expected) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date " + text)
                .line(2000, 450, "$10.00").build(), new ExtractionHints(currency, 0.70));
        assertThat(f.date()).isEqualTo(LocalDate.parse(expected));
        assertThat(f.fieldConfidence()).containsKey("date");
    }

    @ParameterizedTest
    @ValueSource(strings = {"31/02/2025", "13/13/2025", "00/05/2025", "2025-02-30", "31 Feb 2025", "Sep 31, 2025"})
    void an_impossible_date_is_not_guessed(String text) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date " + text).build(), USD);
        assertThat(f.date()).isNull();
        assertThat(f.lowConfidenceFields()).contains("date");
        assertThat(f.isMissing("date")).isTrue();
    }

    @Test
    void two_different_dates_with_similar_confidence_are_not_guessed() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date Sep 28, 2025")
                .line(100, 850, "Memo invoice of Aug 3, 2025").build(), USD);
        assertThat(f.date()).isNull();
        assertThat(f.warnings()).anyMatch(w -> w.contains("dates"));
    }

    // ---- check number

    @Test
    void check_number_from_the_top_right() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 100, "No. 5521").build(), USD);
        assertThat(f.chequeNo()).isEqualTo("5521");
    }

    @Test
    void a_no_label_on_the_left_is_not_the_check_number() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 850, "Ref No. 9912").line(2000, 450, "$5.00").build(), USD);
        assertThat(f.chequeNo()).isNull();
        assertThat(f.isMissing("chequeNo")).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Check No 7788|7788", "Cheque No. 123456|123456", "Chq No: 004411|004411", "Check # 90210|90210"})
    void labelled_check_number(String text, String expected) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 880, text).build(), USD);
        assertThat(f.chequeNo()).isEqualTo(expected);
    }

    @Test
    void check_number_falls_back_to_the_micr_line() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, US_MICR).build(), USD);
        assertThat(f.chequeNo()).isEqualTo("5521");
    }

    @Test
    void a_printed_number_that_differs_from_the_micr_number_is_flagged() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 100, "No. 5522")
                .line(100, 1000, US_MICR).build(), USD);
        assertThat(f.lowConfidenceFields()).contains("chequeNo");
        assertThat(f.warnings()).anyMatch(w -> w.contains("5522") && w.contains("5521"));
    }

    // ---- MICR

    @Test
    void us_micr_with_a_valid_routing_number() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, US_MICR).build(), USD);
        assertThat(f.micr()).contains("021000021").contains("1234567890").contains("5521");
        assertThat(f.lowConfidenceFields()).doesNotContain("micr");
    }

    @Test
    void us_micr_with_a_bad_routing_checksum_is_flagged() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, ": 021000022 : 1234567890 5521").build(), USD);
        assertThat(f.micr()).contains("021000022");
        assertThat(f.lowConfidenceFields()).contains("micr");
        assertThat(f.warnings()).anyMatch(w -> w.toLowerCase().contains("checksum"));
    }

    @Test
    void aba_checksum() {
        assertThat(CheckExtractor.validAba("021000021")).isTrue();
        assertThat(CheckExtractor.validAba("011401533")).isTrue();
        assertThat(CheckExtractor.validAba("021000022")).isFalse();
        assertThat(CheckExtractor.validAba("12345678")).isFalse();
    }

    @Test
    void indian_micr_gives_cheque_number_and_the_9_digit_code() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, "123456 400002012 000010").build(), INR);
        assertThat(f.micr()).contains("400002012");
        assertThat(f.chequeNo()).isEqualTo("123456");
        assertThat(f.lowConfidenceFields()).doesNotContain("micr");
    }

    @Test
    void micr_symbols_read_as_punctuation_do_not_matter() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, "|:'123456' 400002012: 000010|").build(), INR);
        assertThat(f.micr()).contains("400002012");
        assertThat(f.chequeNo()).isEqualTo("123456");
    }

    @Test
    void a_micr_line_is_never_read_as_an_amount() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, ": 021000021 : 1234567.90 5521").build(), USD);
        assertThat(f.amount()).isNull();
    }

    @Test
    void no_micr_line_means_micr_is_missing() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().build(), USD);
        assertThat(f.micr()).isNull();
        assertThat(f.isMissing("micr")).isTrue();
    }

    // ---- payer

    @Test
    void payer_is_the_top_left_name_before_the_address() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(2000, 100, "No. 5521").build(), USD);
        assertThat(f.payer()).isEqualTo("Acme Trading Co");
    }

    @Test
    void payer_can_span_up_to_three_lines_and_stops_at_the_address() {
        var page = PageBuilder.page().line(100, 100, "Rao and Sons").line(100, 150, "Trading Private Limited")
                .line(100, 200, "Plot 14 MG Road").line(100, 250, "Pune 411001").line(100, 800, "Memo Invoice 8841").line(2000, 100, "No. 5521").build();
        assertThat(extractor.extract(page, INR).payer()).isEqualTo("Rao and Sons Trading Private Limited");
    }

    @Test
    void payer_is_missing_when_the_top_left_holds_no_name() {
        var page = PageBuilder.page().line(100, 600, "Pay to the order of Global Supplies").line(2000, 100, "No. 5521").build();
        assertThat(extractor.extract(page, USD).payer()).isNull();
    }

    @Test
    void low_confidence_payer_is_flagged() {
        var page = PageBuilder.page().line(100, 100, "Acme Trading Co", 0.35).line(100, 150, "123 Main Street").line(100, 800, "Memo Invoice 8841").build();
        CheckFields f = extractor.extract(page, USD);
        assertThat(f.payer()).isEqualTo("Acme Trading Co");
        assertThat(f.lowConfidenceFields()).contains("payer");
    }

    @Test
    void an_empty_page_has_every_field_missing() {
        CheckFields f = extractor.extract(OcrResult.empty(), USD);
        assertThat(f.fieldConfidence()).isEmpty();
        assertThat(f.lowConfidenceFields()).containsExactlyInAnyOrder("payer", "amount", "date", "chequeNo", "micr");
    }

    @Test
    void an_at_sign_in_a_numeric_micr_token_is_a_zero() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(100, 1000, "|@21000021| 1234567890 5521").build(), USD);
        assertThat(f.micr()).contains("021000021");
        assertThat(f.lowConfidenceFields()).doesNotContain("micr");
    }

    @Test
    void memo_is_the_text_after_the_memo_or_for_label() {
        assertThat(extractor.memo(PageBuilder.page().usFrame().build())).isEqualTo("Invoice 8841");
        assertThat(extractor.memo(PageBuilder.page().line(100, 600, "For: Invoice 2210").build())).isEqualTo("Invoice 2210");
        assertThat(extractor.memo(PageBuilder.page().line(100, 600, "For sale by owner").build())).isNull();
        assertThat(extractor.memo(OcrResult.empty())).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"05/06/2025|INR|2025-06-05", "05/06/2025|USD|2025-05-06", "3.4.25|INR|2025-04-03"})
    void an_ambiguous_numeric_date_follows_the_currency_convention_but_is_flagged(String text, String currency, String expected) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date " + text)
                .line(2000, 450, "$10.00").build(), new ExtractionHints(currency, 0.70));
        assertThat(f.date()).isEqualTo(LocalDate.parse(expected));
        assertThat(f.lowConfidenceFields()).contains("date");
        assertThat(f.isMissing("date")).isFalse();
        assertThat(f.warnings()).contains("day and month order assumed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"05/05/2025", "28/09/2025", "09/28/2025", "2025-05-06", "5 May 2025"})
    void equal_parts_or_a_part_above_12_or_a_named_month_are_not_ambiguous(String text) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date " + text)
                .line(2000, 450, "$10.00").build(), INR);
        assertThat(f.date()).isNotNull();
        assertThat(f.lowConfidenceFields()).doesNotContain("date");
        assertThat(f.warnings()).doesNotContain("day and month order assumed");
    }

    @ParameterizedTest
    @ValueSource(strings = {"28.09.2025", "28.09.25", "31.02.2025", "2025-09-28", "28/09/2025", "Sep 28, 2025"})
    void a_date_is_never_read_as_an_amount(String text) {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date " + text).build(), INR);
        assertThat(f.amount()).isNull();
        assertThat(f.isMissing("amount")).isTrue();
        assertThat(f.lowConfidenceFields()).contains("amount");
    }

    @Test
    void a_dotted_date_does_not_compete_with_the_real_amount() {
        CheckFields f = extractor.extract(PageBuilder.page().usFrame().line(1700, 250, "Date 28.09.2025")
                .line(2000, 450, "1,250.00").build(), INR);
        assertThat(f.amount()).isEqualByComparingTo("1250.00");
        assertThat(f.date()).isEqualTo(LocalDate.of(2025, 9, 28));
    }
}
