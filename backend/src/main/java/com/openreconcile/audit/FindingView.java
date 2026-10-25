package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/** One audit finding as returned by the API. */
public record FindingView(long id,
                          long runId,
                          String source,
                          String ruleCode,
                          String severity,
                          Long historyId,
                          Long proposalId,
                          Long paymentId,
                          Long invoiceId,
                          String title,
                          String detail,
                          JsonNode evidence,
                          String status,
                          int timesSeen,
                          Instant createdAt,
                          Instant lastSeenAt,
                          String resolvedBy,
                          Instant resolvedAt,
                          String resolutionNote) {}
