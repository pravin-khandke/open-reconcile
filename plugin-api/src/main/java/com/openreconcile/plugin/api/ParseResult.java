package com.openreconcile.plugin.api;

import java.util.List;

/** What a plugin found in one file. Lists are never null and cannot be modified. */
public record ParseResult(
        List<PaymentRecord> payments,
        List<InvoiceRecord> invoices,
        List<CustomerRecord> customers,
        List<String> warnings) {

    public ParseResult {
        payments = payments == null ? List.of() : List.copyOf(payments);
        invoices = invoices == null ? List.of() : List.copyOf(invoices);
        customers = customers == null ? List.of() : List.copyOf(customers);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static ParseResult ofPayments(List<PaymentRecord> payments) {
        return new ParseResult(payments, null, null, null);
    }
}
