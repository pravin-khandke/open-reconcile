package com.openreconcile.plugin.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One payment line from a bank file. {@code amount} is never negative when {@code direction} is known.
 * {@code sourceType} is one of {@code ACH}, {@code STATEMENT} or {@code CHECK}. Fields a file does not
 * carry are null.
 */
public record PaymentRecord(
        BigDecimal amount,
        String currency,
        LocalDate date,
        String reference,
        String utr,
        String chequeNo,
        String narration,
        String payer,
        Direction direction,
        boolean returnEntry,
        String entryDescription,
        String sourceType) {

    public PaymentRecord {
        direction = direction == null ? Direction.UNKNOWN : direction;
    }
}
