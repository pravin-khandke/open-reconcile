package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;

/** One payment as it was when the match history row was written. */
public record SnapshotPayment(long id,
                              String source,
                              BigDecimal amount,
                              String currency,
                              LocalDate date,
                              String reference,
                              String utr,
                              String chequeNo,
                              String payer,
                              String narration,
                              String status,
                              boolean returnEntry,
                              boolean proposable,
                              boolean needsManualEntry,
                              Set<String> lowOcrFields,
                              String approvedBy) {
    private static final ObjectMapper JSON = new ObjectMapper();
}
