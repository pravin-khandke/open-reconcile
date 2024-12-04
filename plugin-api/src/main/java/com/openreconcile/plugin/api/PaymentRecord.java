package com.openreconcile.plugin.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * One payment line from a bank file. {@code amount} is never negative when {@code direction} is known.
 * {@code sourceType} is one of {@code ACH}, {@code STATEMENT} or {@code CHECK}. Fields a file does not
 * carry are null. {@code attributes} holds free-form extra facts about the record (for example OCR
 * confidence per field). It is never null and cannot be modified.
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
        String sourceType,
        Map<String, String> attributes) {

    public PaymentRecord {
        direction = direction == null ? Direction.UNKNOWN : direction;
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    /** Kept so plugins compiled against the earlier API keep working. Same as an empty attribute map. */
    public PaymentRecord(BigDecimal amount, String currency, LocalDate date, String reference, String utr,
                         String chequeNo, String narration, String payer, Direction direction,
                         boolean returnEntry, String entryDescription, String sourceType) {
        this(amount, currency, date, reference, utr, chequeNo, narration, payer, direction, returnEntry,
                entryDescription, sourceType, Map.of());
    }
}
