package com.openreconcile.review;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One line of the review queue. */
public record QueueRow(long id, String payer, BigDecimal amount, String currency, LocalDate date, String status,
                       boolean needsManualEntry, int lowConfidenceCount, String matchCase, BigDecimal confidence) {}
