package com.openreconcile.profile;

/**
 * What an output column can carry. One export row is one CONFIRMED allocation, so the allocation fields repeat
 * the payment fields for every invoice a split payment covers.
 */
public enum ExportField {
    PAYMENT_DATE(Kind.DATE, "payment.date"),
    PAYMENT_REF(Kind.TEXT, "payment.reference, else payment.utr, else payment.cheque_no (first non blank)"),
    PAYER(Kind.TEXT, "payment.payer"),
    CUSTOMER_REF(Kind.TEXT, "customer.external_ref of the customer who owns the allocated invoice"),
    CUSTOMER_NAME(Kind.TEXT, "customer.name of the customer who owns the allocated invoice"),
    INVOICE_NO(Kind.TEXT, "invoice.number of the allocated invoice"),
    APPLIED_AMOUNT(Kind.AMOUNT, "allocation.amount of the CONFIRMED allocation (this row)"),
    PAYMENT_AMOUNT(Kind.AMOUNT, "payment.amount (the whole payment, repeated on every row of a split)"),
    CURRENCY(Kind.TEXT, "payment.currency"),
    MATCH_CASE(Kind.TEXT, "match_case of the proposal the payment was approved from (blank if the proposal is gone)"),
    STATUS(Kind.TEXT, "payment status after the export: always EXPORTED, also on a re-export");

    public enum Kind { TEXT, DATE, AMOUNT }

    private final Kind kind;
    private final String source;

    ExportField(Kind kind, String source) {
        this.kind = kind;
        this.source = source;
    }

    public Kind kind() { return kind; }

    /** True for cells that are text: only these are protected against spreadsheet formula injection. */
    public boolean isText() { return kind == Kind.TEXT; }

    /** Where the value comes from, for documentation and the admin screen. */
    public String source() { return source; }
}
