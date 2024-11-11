package com.openreconcile.plugin.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One invoice line from a file. Fields a file does not carry are null. */
public record InvoiceRecord(
        String invoiceNumber,
        String customerRef,
        BigDecimal amount,
        String currency,
        LocalDate issueDate,
        LocalDate dueDate) {}
