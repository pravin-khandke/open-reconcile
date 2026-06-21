package com.openreconcile.audit;

import java.math.BigDecimal;

/**
 * The matching and audit settings in force when a history snapshot was written, so rules stay
 * deterministic when an admin changes a threshold later.
 */
public record SnapshotSettings(BigDecimal amountTolerance,
                               int dateWindowDays,
                               int maxSplitInvoices,
                               BigDecimal confidenceLow,
                               BigDecimal confidenceHigh,
                               BigDecimal ocrLowConfidence) {
    public SnapshotSettings {
        amountTolerance = amountTolerance == null ? BigDecimal.ZERO : amountTolerance;
        dateWindowDays = dateWindowDays <= 0 ? 30 : dateWindowDays;
        maxSplitInvoices = maxSplitInvoices <= 0 ? 6 : maxSplitInvoices;
        confidenceLow = confidenceLow == null ? new BigDecimal("0.60") : confidenceLow;
        confidenceHigh = confidenceHigh == null ? new BigDecimal("0.90") : confidenceHigh;
        ocrLowConfidence = ocrLowConfidence == null ? new BigDecimal("0.70") : ocrLowConfidence;
    }

    public static SnapshotSettings defaults() {
        return new SnapshotSettings(BigDecimal.ZERO, 30, 6, new BigDecimal("0.60"), new BigDecimal("0.90"),
                new BigDecimal("0.70"));
    }
}
