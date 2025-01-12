package com.openreconcile.matching;

/** How a payment relates to the invoices proposed for it. */
public enum MatchCase {
    /** One payment, one invoice, the same amount (within AMOUNT_TOLERANCE). */
    EXACT,
    /** One invoice and the payment is larger. The excess is a difference, never applied automatically. */
    OVERPAYMENT,
    /** One invoice and the payment is smaller. The invoice stays partly open. */
    UNDERPAYMENT,
    /** One payment for several invoices. */
    SPLIT,
    /** Several payments for one invoice. Produced when proposals are built, not by {@link MatchClassifier}. */
    MULTI_PAYMENT,
    /** Nothing plausible to propose. */
    UNMATCHED
}
