package com.openreconcile.matching;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Names the kind of match between one payment and the invoices chosen for it. All arithmetic is on integer
 * units of 0.0001 ({@link MinorUnits}).
 *
 * <p>difference = payment amount minus the total remaining of the invoices. Positive is an excess, negative
 * is a shortfall. Zero within AMOUNT_TOLERANCE (the boundary included) counts as balanced.
 * <ul>
 *   <li>No invoice with money left: UNMATCHED (the difference is the whole payment).</li>
 *   <li>One invoice: balanced is EXACT, an excess is OVERPAYMENT, a shortfall is UNDERPAYMENT.</li>
 *   <li>Several invoices: always SPLIT, balanced or not. When the difference is not zero (a partial split, or
 *       an over-split where the payment is larger) the case stays SPLIT and the proposal carries the
 *       difference and a warning flag, so a reviewer sees it. The case is decided by the number of invoices.</li>
 * </ul>
 * MULTI_PAYMENT never comes from here: it needs several payments and is produced when proposals are built.
 */
@Component
public class MatchClassifier {
    private final Supplier<BigDecimal> tolerance;

    @Autowired
    public MatchClassifier(SettingsService settings) {
        this(() -> settings.getDecimal(SettingKey.AMOUNT_TOLERANCE));
    }

    MatchClassifier(Supplier<BigDecimal> tolerance) {
        this.tolerance = tolerance;
    }

    public MatchResult classify(Payment payment, List<Invoice> invoices) {
        return classify(payment, invoices, MinorUnits.toleranceUnits(tolerance.get()));
    }

    MatchResult classify(Payment payment, List<Invoice> invoices, long toleranceUnits) {
        long total = 0;
        int count = 0;
        for (Invoice inv : invoices) {
            if (inv == null || inv.getRemaining() == null || inv.getRemaining().signum() <= 0) continue;
            total += MinorUnits.toUnits(inv.getRemaining());
            count++;
        }
        long difference = MinorUnits.toUnits(payment.getAmount()) - total;
        BigDecimal diff = MinorUnits.fromUnits(difference);
        if (count == 0) return new MatchResult(MatchCase.UNMATCHED, diff);
        if (count > 1) return new MatchResult(MatchCase.SPLIT, diff);
        if (Math.abs(difference) <= toleranceUnits) return new MatchResult(MatchCase.EXACT, diff);
        return new MatchResult(difference > 0 ? MatchCase.OVERPAYMENT : MatchCase.UNDERPAYMENT, diff);
    }

    /** True when the difference is within the tolerance. */
    boolean balanced(BigDecimal difference) {
        return Math.abs(MinorUnits.toUnits(difference)) <= MinorUnits.toleranceUnits(tolerance.get());
    }
}
