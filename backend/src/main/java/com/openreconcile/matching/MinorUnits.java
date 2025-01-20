package com.openreconcile.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money as integers. The database stores amounts as NUMERIC(19,4), so the matching code works in units of
 * 0.0001. INR and USD use 2 decimals and fit exactly (1.00 = 10,000 units), and so does any currency the
 * system accepts (up to 4 decimals). Subset sums are therefore exact and no double is ever used.
 */
public final class MinorUnits {
    public static final int SCALE = 4;

    private MinorUnits() {}

    /** Exact conversion. Throws ArithmeticException for more than 4 decimals or a value that overflows a long. */
    public static long toUnits(BigDecimal amount) {
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY).unscaledValue().longValueExact();
    }

    public static BigDecimal fromUnits(long units) {
        return BigDecimal.valueOf(units, SCALE);
    }

    /** A tolerance is rounded down, so a value finer than 0.0001 can never make matching looser. */
    public static long toleranceUnits(BigDecimal tolerance) {
        return tolerance.setScale(SCALE, RoundingMode.DOWN).unscaledValue().longValueExact();
    }
}
