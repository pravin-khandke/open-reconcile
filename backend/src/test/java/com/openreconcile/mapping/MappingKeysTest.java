package com.openreconcile.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MappingKeysTest {

    @Test
    void us_micr_key_ignores_symbols_and_the_check_number() {
        String key = MicrKey.of(": 021000021 : 1234567890 5521");
        assertThat(key).isEqualTo("US:021000021:1234567890");
        assertThat(MicrKey.of("021000021 1234567890 9999")).isEqualTo(key);
        assertThat(MicrKey.of("021000021 1234567890")).isEqualTo(key);
        assertThat(MicrKey.of("021000021 9999999999 5521")).isNotEqualTo(key);
    }

    @Test
    void routing_only_micr_uses_the_routing_number() {
        assertThat(MicrKey.of("021000021")).isEqualTo("US:021000021");
    }

    @Test
    void indian_micr_keeps_the_whole_digit_sequence() {
        String key = MicrKey.of("000123 400002012 000010");
        assertThat(key).isEqualTo("RAW:000123400002012000010");
        assertThat(MicrKey.of("000124 400002012 000010")).isNotEqualTo(key);
        assertThat(MicrKey.of("|:'000123' 400002012: 000010|")).isEqualTo(key);
    }

    @Test
    void unusable_micr_values_have_no_key() {
        assertThat(MicrKey.of(null)).isNull();
        assertThat(MicrKey.of("   ")).isNull();
        assertThat(MicrKey.of("abc")).isNull();
        assertThat(MicrKey.of("12345")).isNull();
        assertThat(MicrKey.of("9".repeat(200))).isNull();
    }

    @Test
    void alias_key_normalises_case_spacing_and_punctuation() {
        assertThat(AliasKey.of("ACME  Traders, Pvt. Ltd.")).isEqualTo("acme traders pvt ltd");
        assertThat(AliasKey.of(" acme   traders pvt ltd ")).isEqualTo("acme traders pvt ltd");
        assertThat(AliasKey.of("José  Ñandú")).isEqualTo("josé ñandú");
    }

    @Test
    void unusable_alias_values_have_no_key() {
        assertThat(AliasKey.of(null)).isNull();
        assertThat(AliasKey.of("   ")).isNull();
        assertThat(AliasKey.of("a")).isNull();
        assertThat(AliasKey.of("...")).isNull();
        assertThat(AliasKey.of("a".repeat(300))).isNull();
    }
}
