package com.openreconcile.audit;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** One row of the match history list API. The full snapshot is available from the detail endpoint. */
public record HistoryView(long id,
                          Long proposalId,
                          String event,
                          String matchCase,
                          BigDecimal confidence,
                          BigDecimal difference,
                          BigDecimal totalPayment,
                          BigDecimal totalAllocated,
                          String currency,
                          String actor,
                          String source,
                          Instant occurredAt,
                          List<Long> paymentIds,
                          List<Long> invoiceIds) {}
