package com.openreconcile.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportFileRepository extends JpaRepository<ImportFile, Long> {
    /** The row holding this hash, when one is QUEUED, RUNNING or DONE. */
    Optional<ImportFile> findFirstBySha256AndStatusIn(String sha256, Collection<String> statuses);

    List<ImportFile> findByStatusOrderByIdAsc(String status);

    List<ImportFile> findByStoredPathIsNotNullAndCreatedAtBefore(Instant cutoff);
}
