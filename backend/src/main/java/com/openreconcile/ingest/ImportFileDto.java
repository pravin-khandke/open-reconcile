package com.openreconcile.ingest;

import com.openreconcile.domain.ImportFile;
import java.time.Instant;

/** What the API shows of an import. The stored path stays on the server. */
public record ImportFileDto(Long id, String originalName, String sha256, String kind, String status, String message,
                            Instant createdAt, Instant finishedAt, Integer rowsImported, Integer rowsSkipped,
                            Long inputProfileId, Long duplicateOf, String source) {
    public static ImportFileDto of(ImportFile f) {
        return new ImportFileDto(f.getId(), f.getOriginalName(), f.getSha256(), f.getKind(), f.getStatus(),
                f.getMessage(), f.getCreatedAt(), f.getFinishedAt(), f.getRowsImported(), f.getRowsSkipped(),
                f.getInputProfileId(), f.getDuplicateOf(), f.getSource());
    }
}
