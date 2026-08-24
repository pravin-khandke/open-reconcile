package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * A payment dated far outside the invoice's issue-to-due range (more than the date window before the
 * issue date or after the due date) can mean a wrong invoice or a wrong date. Reported as a warning.
 */
@Component
public class DateOutsideWindowRule implements DeterministicRule {
    public static final String CODE = "DATE_OUTSIDE_WINDOW";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment date is outside the invoice window"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            int window = m.settings().dateWindowDays();
            for (SnapshotAllocation a : m.allocations()) {
                SnapshotPayment p = RuleSupport.payment(m, a.paymentId());
                SnapshotInvoice inv = RuleSupport.invoice(m, a.invoiceId());
                if (p == null || inv == null || p.date() == null || inv.issueDate() == null || inv.dueDate() == null) continue;
                LocalDate first = inv.issueDate().minusDays(window);
                LocalDate last = inv.dueDate().plusDays(window);
                if (p.date().isBefore(first) || p.date().isAfter(last)) {
                    long days = p.date().isBefore(first) ? ChronoUnit.DAYS.between(p.date(), first)
                            : ChronoUnit.DAYS.between(last, p.date());
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, p.id(), inv.id(), "",
                            "Payment date is outside the invoice window",
                            "payment " + p.id() + " is dated " + p.date() + ", " + days + " day(s) outside the "
                                    + window + " day window around invoice " + inv.number() + " (" + inv.issueDate()
                                    + " to " + inv.dueDate() + ")",
                            evidence("paymentDate", p.date().toString(), "issueDate", inv.issueDate().toString(),
                                    "dueDate", inv.dueDate().toString(), "daysOutside", days,
                                    "dateWindowDays", window, "invoiceNumber", inv.number())));
                }
            }
        }
        return out;
    }
}
