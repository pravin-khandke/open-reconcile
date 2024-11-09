package com.openreconcile.ingest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/**
 * One NACHA entry detail record (type 6) with the batch header and addenda context a payment needs.
 *
 * <p>The first seven components are the core entry. The rest are appended: the return reason code (set
 * only for return addenda 99), company name and entry description from the batch header, the joined
 * payment related information of type 05 addenda (null when none), and the settlement date derived from
 * the batch header's Julian day (null when blank).
 *
 * <p>Zero-dollar prenotes and notification-of-change codes (23, 28, 33, 38 and 24, 29, 34, 39) are kept
 * with amount 0.00.
 */
public record NachaEntry(
        String transactionCode,
        BigDecimal amount,
        String individualName,
        String individualId,
        String traceNumber,
        LocalDate effectiveDate,
        boolean isReturn,
        String returnReasonCode,
        String companyName,
        String companyEntryDescription,
        String addendaInfo,
        LocalDate settlementDate) {

    static final Set<String> CREDIT_CODES = Set.of("21", "22", "23", "24", "31", "32", "33", "34");
    static final Set<String> DEBIT_CODES = Set.of("26", "27", "28", "29", "36", "37", "38", "39");

    public boolean isCredit() {
        return CREDIT_CODES.contains(transactionCode);
    }

    public boolean isDebit() {
        return DEBIT_CODES.contains(transactionCode);
    }
}
