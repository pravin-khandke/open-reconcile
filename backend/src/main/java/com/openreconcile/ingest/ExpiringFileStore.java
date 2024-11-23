package com.openreconcile.ingest;

import java.time.Instant;

/**
 * A place that keeps files only for the retention period. {@link RetentionJob} calls
 * {@code purgeOlderThan} on every bean that implements this. Later features that store files (for
 * example check images) register themselves by implementing it. Database rows are never deleted here.
 */
public interface ExpiringFileStore {
    /** Deletes stored files created before the cutoff. Returns how many files were deleted. */
    int purgeOlderThan(Instant cutoff);
}
