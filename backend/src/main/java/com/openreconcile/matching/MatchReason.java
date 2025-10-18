package com.openreconcile.matching;

/** Which search stage produced a candidate. */
public enum MatchReason {
    UTR, CHEQUE_NO, INVOICE_NO_IN_NARRATION, TRIGRAM_NAME, LEVENSHTEIN_INVOICE_NO, FULLTEXT,
    CUSTOMER_ALIAS, MICR_MAPPING
}
