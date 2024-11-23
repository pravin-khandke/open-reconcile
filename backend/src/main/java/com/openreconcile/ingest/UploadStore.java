package com.openreconcile.ingest;

import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Keeps the received bytes of every import. Files are named {@code <importFileId>-<sha256 first 16 hex>.bin}
 * inside {@code app.storage.dir}. The user supplied file name is never part of a path.
 */
@Component
public class UploadStore implements ExpiringFileStore {
    private static final Logger log = LoggerFactory.getLogger(UploadStore.class);

    private final Path root;
    private final ImportFileRepository files;

    @Autowired
    public UploadStore(@Value("${app.storage.dir}") String dir, ImportFileRepository files) {
        this.root = Paths.get(dir).toAbsolutePath().normalize();
        this.files = files;
    }

    /** Writes the bytes (through a temp file, then a move) and returns the stored path. */
    public Path save(long importFileId, String sha256, byte[] content) throws IOException {
        Files.createDirectories(root);
        Path target = root.resolve(importFileId + "-" + sha256.substring(0, 16) + ".bin");
        Path tmp = Files.createTempFile(root, ".upload-", ".tmp");
        try {
            Files.write(tmp, content);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        return target;
    }

    public byte[] read(String storedPath) throws IOException {
        return Files.readAllBytes(inside(storedPath));
    }

    private Path inside(String storedPath) throws IOException {
        Path p = Paths.get(storedPath).toAbsolutePath().normalize();
        if (!p.startsWith(root)) throw new IOException("stored path is outside the storage directory");
        return p;
    }

    @Override
    public int purgeOlderThan(Instant cutoff) {
        int deleted = 0;
        for (ImportFile f : files.findByStoredPathIsNotNullAndCreatedAtBefore(cutoff)) {
            try {
                Files.deleteIfExists(inside(f.getStoredPath()));
                f.setStoredPath(null);
                files.save(f);
                deleted++;
            } catch (IOException | RuntimeException e) {
                log.warn("Could not purge stored upload of import {}: {}", f.getId(), e.toString());
            }
        }
        return deleted;
    }
}
