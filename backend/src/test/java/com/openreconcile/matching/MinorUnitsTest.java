package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MinorUnitsTest {
    @Test
    void two_and_four_decimal_amounts_become_exact_integers() {
        assertThat(MinorUnits.toUnits(new BigDecimal("12.34"))).isEqualTo(123_400L);
        assertThat(MinorUnits.toUnits(new BigDecimal("0.0001"))).isEqualTo(1L);
        assertThat(MinorUnits.toUnits(new BigDecimal("1000"))).isEqualTo(10_000_000L);
    }

    @Test
    void round_trip_keeps_every_digit() {
        BigDecimal v = new BigDecimal("123456789.1234");
        assertThat(MinorUnits.fromUnits(MinorUnits.toUnits(v))).isEqualByComparingTo(v);
        assertThat(MinorUnits.fromUnits(5L).scale()).isEqualTo(MinorUnits.SCALE);
    }

    @Test
    void an_amount_with_more_than_four_decimals_is_refused_not_rounded() {
        assertThatThrownBy(() -> MinorUnits.toUnits(new BigDecimal("1.00005"))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void tolerance_rounds_down_so_it_is_never_looser_than_configured() {
        assertThat(MinorUnits.toleranceUnits(new BigDecimal("0.05"))).isEqualTo(500L);
        assertThat(MinorUnits.toleranceUnits(new BigDecimal("0.00019"))).isEqualTo(1L);
        assertThat(MinorUnits.toleranceUnits(new BigDecimal("0"))).isZero();
    }
}
