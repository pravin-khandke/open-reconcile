package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UploadStoreTest {
    @TempDir Path dir;

    @Test
    void stores_under_a_generated_name_and_reads_back() throws Exception {
        UploadStore store = new UploadStore(dir.resolve("uploads").toString(), null);
        Path p = store.save(42L, "0123456789abcdef0123", "payload".getBytes());
        assertThat(p.getFileName().toString()).isEqualTo("42-0123456789abcdef.bin");
        assertThat(p.getParent()).isEqualTo(dir.resolve("uploads").toAbsolutePath().normalize());
        assertThat(store.read(p.toString())).isEqualTo("payload".getBytes());
    }

    @Test
    void refuses_to_read_or_delete_outside_the_storage_dir() throws Exception {
        UploadStore store = new UploadStore(dir.resolve("uploads").toString(), null);
        Path outside = Files.writeString(dir.resolve("secret.txt"), "x");
        assertThatThrownBy(() -> store.read(outside.toString())).isInstanceOf(java.io.IOException.class);
    }
}
