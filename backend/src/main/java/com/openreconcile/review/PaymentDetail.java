package com.openreconcile.review;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** What the review screen shows for one payment. */
public record PaymentDetail(
        long id, long version, String source, String status, String direction, BigDecimal amount, String currency,
        LocalDate date, String payer, String chequeNo, String utr, String reference, String narration,
        boolean proposable, boolean needsManualEntry, boolean returnEntry, Integer sourcePage, String imageUrl,
        List<String> lowConfidenceFields, List<String> manuallyCorrectedFields, Map<String, Double> confidence,
        ProposalView proposal, List<String> warnings, String approvedBy, Instant approvedAt,
        boolean unmatchedByDecision, String unmatchedReason, String micr) {

    public record ProposalView(long id, String matchCase, BigDecimal difference, BigDecimal confidence, boolean warning,
                               boolean contested, boolean edited, boolean confirmed, List<String> evidence,
                               List<Long> paymentIds, List<AllocationView> allocations, BigDecimal allocatedTotal) {}

    public record AllocationView(long paymentId, long invoiceId, String invoiceNumber, long customerId,
                                 String customerName, String currency, BigDecimal invoiceAmount,
                                 BigDecimal invoiceRemaining, BigDecimal amount, String status) {}
}
