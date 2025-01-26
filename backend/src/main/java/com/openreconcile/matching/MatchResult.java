package com.openreconcile.matching;

import java.math.BigDecimal;

/**
 * The classification of a payment against some invoices.
 *
 * @param difference the payment amount minus the total remaining of the invoices, scale 4. Positive is an
 *                   excess, negative is a shortfall.
 */
public record MatchResult(MatchCase matchCase, BigDecimal difference) {}
