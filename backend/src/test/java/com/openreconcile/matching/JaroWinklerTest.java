package com.openreconcile.matching;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JaroWinklerTest {

    @Test
    void jaro_winkler_scott_vs_skott_above_0_8() {
        assertThat(JaroWinkler.similarity("scott", "skott")).isGreaterThan(0.8);
    }

    @Test
    void known_reference_values() {
        assertThat(JaroWinkler.similarity("martha", "marhta")).isCloseTo(0.9611, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(JaroWinkler.similarity("dixon", "dicksonx")).isCloseTo(0.8133, org.assertj.core.data.Offset.offset(0.0001));
        assertThat(JaroWinkler.similarity("abc", "xyz")).isZero();
    }

    @Test
    void equal_non_empty_is_one_and_empty_or_null_is_zero() {
        assertThat(JaroWinkler.similarity("same", "same")).isEqualTo(1.0);
        assertThat(JaroWinkler.similarity("", "")).isZero();
        assertThat(JaroWinkler.similarity(null, "x")).isZero();
        assertThat(JaroWinkler.similarity("x", null)).isZero();
        assertThat(JaroWinkler.similarity("", "x")).isZero();
    }

    @Test
    void unicode_names_do_not_crash() {
        assertThat(JaroWinkler.similarity("श्रीनिवासन", "श्रीनिवास")).isGreaterThan(0.9);
        assertThat(JaroWinkler.similarity("josé", "jose")).isBetween(0.8, 1.0);
        assertThat(JaroWinkler.similarity("😀😀", "😀x")).isBetween(0.0, 1.0);
    }
}
