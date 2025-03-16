package com.openreconcile.export;

import com.openreconcile.profile.ExportField;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One exported line: one CONFIRMED allocation with the payment, customer and invoice it belongs to. The sources
 * of each field are documented on {@link ExportField}.
 */
public record ExportRow(long paymentId, LocalDate paymentDate, String paymentRef, String payer, String customerRef,
                        String customerName, String invoiceNo, BigDecimal appliedAmount, BigDecimal paymentAmount,
                        String currency, String matchCase, String status) {
    /** A String, LocalDate or BigDecimal, or null when the source is empty. */
    public Object value(ExportField f) {
        return switch (f) {
            case PAYMENT_DATE -> paymentDate;
            case PAYMENT_REF -> paymentRef;
            case PAYER -> payer;
            case CUSTOMER_REF -> customerRef;
            case CUSTOMER_NAME -> customerName;
            case INVOICE_NO -> invoiceNo;
            case APPLIED_AMOUNT -> appliedAmount;
            case PAYMENT_AMOUNT -> paymentAmount;
            case CURRENCY -> currency;
            case MATCH_CASE -> matchCase;
            case STATUS -> status;
        };
    }
}
