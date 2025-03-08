package com.openreconcile.review;

import java.math.BigDecimal;

/**
 * Request bodies of the review API. A {@code version} is the payment version the reviewer last saw. It is
 * required for every change (400 when missing, 409 when it is not the current one).
 */
public final class ReviewModels {
    private ReviewModels() {}

    /** A null field is left alone. An empty string clears an optional text field. */
    public record EditRequest(Long version, String payer, String amount, String currency, String date, String chequeNo,
                              String utr, String reference, String narration, String direction) {}

    public record LinkRequest(Long version, Long invoiceId, BigDecimal amount) {}

    public record ApproveRequest(Long version, Boolean confirmOverpayment, Boolean confirmUnderpayment,
                                 Boolean acknowledgeLowConfidence) {}

    public record UnmatchedRequest(Long version, String reason) {}

    public record VersionRequest(Long version) {}
}
