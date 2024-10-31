package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class NumberDateParsingTest {

    @Test
    void lakh_grouping_parses() {
        assertThat(NumberDateParsing.parseAmount("1,25,000.50")).isEqualTo(new BigDecimal("125000.50"));
        assertThat(NumberDateParsing.parseAmount("10,00,000.00")).isEqualTo(new BigDecimal("1000000.00"));
    }

    @Test
    void western_grouping_parses() {
        assertThat(NumberDateParsing.parseAmount("1,250.50")).isEqualTo(new BigDecimal("1250.50"));
        assertThat(NumberDateParsing.parseAmount("1,250,000")).isEqualTo(new BigDecimal("1250000"));
    }

    @Test
    void parentheses_mean_negative() {
        assertThat(NumberDateParsing.parseAmount("(500.00)")).isEqualTo(new BigDecimal("-500.00"));
    }

    @Test
    void leading_minus_and_plain_numbers_parse() {
        assertThat(NumberDateParsing.parseAmount("-25.00")).isEqualTo(new BigDecimal("-25.00"));
        assertThat(NumberDateParsing.parseAmount(" 125000.5 ")).isEqualTo(new BigDecimal("125000.5"));
        assertThat(NumberDateParsing.parseAmount(".50")).isEqualTo(new BigDecimal("0.50"));
    }

    @Test
    void empty_and_garbage_amounts_are_rejected_with_row_and_column() {
        for (String bad : new String[] {"", "   ", "abc", "$1,250.50", "INR 100", "12,34.00", "1.2.3", "(-5)", "--5"}) {
            assertThatThrownBy(() -> NumberDateParsing.parseAmount(bad, 7, "Amount"))
                    .as("input '%s'", bad)
                    .isInstanceOf(ImportParseException.class)
                    .hasMessageContaining("Row 7")
                    .hasMessageContaining("'Amount'");
        }
        assertThatThrownBy(() -> NumberDateParsing.parseAmount(null)).isInstanceOf(ImportParseException.class);
    }

    @Test
    void dates_parse_in_the_given_format() {
        assertThat(NumberDateParsing.parseDate("28/09/2025", "dd/MM/yyyy")).isEqualTo(LocalDate.of(2025, 9, 28));
        assertThat(NumberDateParsing.parseDate("09/28/2025", "MM/dd/yyyy")).isEqualTo(LocalDate.of(2025, 9, 28));
    }

    @Test
    void bad_dates_are_rejected_with_row_and_column() {
        for (String bad : new String[] {"", "garbage", "31/02/2025", "2025-09-28"}) {
            assertThatThrownBy(() -> NumberDateParsing.parseDate(bad, "dd/MM/yyyy", 3, "Txn Date"))
                    .as("input '%s'", bad)
                    .isInstanceOf(ImportParseException.class)
                    .hasMessageContaining("Row 3")
                    .hasMessageContaining("'Txn Date'");
        }
    }
}
