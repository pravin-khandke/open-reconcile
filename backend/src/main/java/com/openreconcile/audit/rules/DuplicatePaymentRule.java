package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.normalizeName;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Two matched payments from the same payer, for the same amount, currency and date, with no reference
 * at all are likely one payment imported twice. Payments that differ by a reference are left to
 * {@link DuplicateReferenceRule}.
 */
@Component
public class DuplicatePaymentRule implements DeterministicRule {
    public static final String CODE = "DUPLICATE_PAYMENT";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Possible duplicate payment matched twice"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (int i = 0; i < ctx.matches().size(); i++) {
            MatchSnapshot a = ctx.matches().get(i);
            for (int j = i + 1; j < ctx.matches().size(); j++) {
                MatchSnapshot b = ctx.matches().get(j);
                for (SnapshotPayment pa : a.payments()) {
                    for (SnapshotPayment pb : b.payments()) {
                        if (pa.id() == pb.id() || !looksDuplicate(pa, pb)) continue;
                        out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, b, pb.id(), null,
                                "with:" + pa.id(),
                                "Possible duplicate payment matched twice",
                                "payment " + pb.id() + " and payment " + pa.id() + " have the same payer '"
                                        + pb.payer() + "', amount " + RuleSupport.money(pb.amount()) + " " + pb.currency()
                                        + ", date " + pb.date() + " and no reference to tell them apart",
                                evidence("amount", RuleSupport.money(pb.amount()), "currency", pb.currency(),
                                        "date", String.valueOf(pb.date()), "payer", pb.payer(),
                                        "paymentId", pb.id(), "otherPaymentId", pa.id(),
                                        "proposalId", b.proposalId(), "otherProposalId", a.proposalId())));
                    }
                }
            }
        }
        return out;
    }

    private static boolean looksDuplicate(SnapshotPayment a, SnapshotPayment b) {
        if (a.amount() == null || b.amount() == null || a.amount().compareTo(b.amount()) != 0) return false;
        if (!Objects.equals(a.currency(), b.currency())) return false;
        if (!Objects.equals(a.date(), b.date())) return false;
        String payerA = normalizeName(a.payer());
        String payerB = normalizeName(b.payer());
        if (payerA.isEmpty() || !payerA.equals(payerB)) return false;
        return !hasReference(a) && !hasReference(b);
    }

    private static boolean hasReference(SnapshotPayment p) {
        return nonblank(p.utr()) || nonblank(p.reference()) || nonblank(p.chequeNo());
    }

    private static boolean nonblank(String s) {
        return s != null && !s.isBlank();
    }
}
