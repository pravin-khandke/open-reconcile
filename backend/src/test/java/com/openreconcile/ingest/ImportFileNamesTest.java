package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ImportFileNamesTest {

    @Test
    void strips_path_segments_and_control_characters() {
        assertThat(ImportFileNames.sanitize("../../etc/passwd")).isEqualTo("passwd");
        assertThat(ImportFileNames.sanitize("C:\\Users\\bob\\stmt.csv")).isEqualTo("stmt.csv");
        assertThat(ImportFileNames.sanitize("a\u0000b\nc\t.csv")).isEqualTo("abc.csv");
    }

    @Test
    void blank_or_null_becomes_a_placeholder() {
        assertThat(ImportFileNames.sanitize(null)).isEqualTo("unnamed");
        assertThat(ImportFileNames.sanitize("   ")).isEqualTo("unnamed");
        assertThat(ImportFileNames.sanitize("dir/")).isEqualTo("unnamed");
    }

    @Test
    void long_names_are_truncated_but_keep_the_extension() {
        String name = ImportFileNames.sanitize("x".repeat(400) + ".csv");
        assertThat(name).hasSize(255).endsWith(".csv");
    }
}
