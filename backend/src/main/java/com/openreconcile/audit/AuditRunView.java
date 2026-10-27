package com.openreconcile.audit;

import java.time.Instant;

/** One audit run. AI status is SKIPPED, DISABLED, UNAVAILABLE, DONE or FAILED. */
public record AuditRunView(long id,
                           String triggerType,
                           String requestedBy,
                           Instant startedAt,
                           Instant finishedAt,
                           int recordsScanned,
                           int deterministicFindings,
                           int aiFindings,
                           String aiStatus,
                           String aiModel,
                           String aiMessage) {}
