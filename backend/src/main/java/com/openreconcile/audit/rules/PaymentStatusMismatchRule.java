package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** The payment status in a snapshot must agree with the event: approved matches hold APPROVED payments. */
@Component
public class PaymentStatusMismatchRule implements DeterministicRule {
    public static final String CODE = "PAYMENT_STATUS_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment status does not match the event"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            MatchEvent event = MatchEvent.valueOf(m.event() == null ? "PROPOSED" : m.event().toUpperCase(Locale.ROOT));
            for (SnapshotPayment p : m.payments()) {
                boolean ok;
                String expected;
                if (event == MatchEvent.APPROVED || event == MatchEvent.EXPORTED) {
                    ok = "APPROVED".equalsIgnoreCase(p.status()) || "EXPORTED".equalsIgnoreCase(p.status());
                    expected = "APPROVED or EXPORTED";
                } else if (event == MatchEvent.PROPOSED || event == MatchEvent.LINKED || event == MatchEvent.REOPENED) {
                    ok = "PROPOSED".equalsIgnoreCase(p.status());
                    expected = "PROPOSED";
                } else {
                    continue;
                }
                if (!ok) {
                    AuditSeverity severity = (event == MatchEvent.APPROVED || event == MatchEvent.EXPORTED)
                            ? AuditSeverity.CRITICAL : AuditSeverity.WARNING;
                    out.add(FindingDraft.deterministic(CODE, severity, m, p.id(), null, "",
                            "Payment status does not match the event",
                            "event " + event + " expects payment " + p.id() + " to be " + expected
                                    + " but the snapshot has status " + p.status(),
                            evidence("event", event.name(), "expected", expected, "actual", p.status(),
                                    "paymentId", p.id())));
                }
            }
        }
        return out;
    }
}
