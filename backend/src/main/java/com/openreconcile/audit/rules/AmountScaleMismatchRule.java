package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.allocationsFor;
import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotPayment;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Catches decimal and digit slips: when the payment is about ten, a hundred or a thousand times larger
 * or smaller than the amount allocated (within 2 percent), the match likely has a misplaced decimal
 * point or a missing digit. The finding is critical because such a match moves the wrong amount.
 */
@Component
public class AmountScaleMismatchRule implements DeterministicRule {
    public static final String CODE = "AMOUNT_SCALE_MISMATCH";
    private static final double[] FACTORS = {0.001, 0.01, 0.1, 10, 100, 1000};
    private static final double TOLERANCE = 0.02;

    @Override public String code() { return CODE; }
    @Override public String title() { return "Amounts differ by a factor of ten"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                List<SnapshotAllocation> allocs = allocationsFor(m, p.id());
                if (allocs.isEmpty()) continue;
                BigDecimal payment = nz(p.amount());
                BigDecimal allocated = RuleSupport.sum(allocs.stream().map(SnapshotAllocation::amount).toList());
                if (payment.signum() <= 0 || allocated.signum() <= 0) continue;
                BigDecimal ratio = payment.divide(allocated, MathContext.DECIMAL64);
                for (double factor : FACTORS) {
                    double relative = Math.abs(ratio.doubleValue() / factor - 1.0);
                    if (relative <= TOLERANCE) {
                        Long invoiceId = allocs.size() == 1 ? allocs.get(0).invoiceId() : null;
                        out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), invoiceId, "",
                                "Amounts differ by a factor of ten",
                                "payment " + p.id() + " is " + money(payment) + " " + p.currency() + " and the allocated"
                                        + " amount is " + money(allocated) + ", a ratio of "
                                        + ratio.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                                        + " (about " + factor + "x): check for a misplaced decimal point or a missing digit",
                                evidence("paymentAmount", money(payment), "allocated", money(allocated),
                                        "currency", p.currency(), "ratio", ratio.doubleValue(),
                                        "matchedFactor", factor)));
                        break;
                    }
                }
            }
        }
        return out;
    }
}
