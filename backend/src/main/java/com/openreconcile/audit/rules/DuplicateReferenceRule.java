package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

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
 * Two different matched payments that share a UTR, reference or check number (with the same amount and
 * currency for a check number) may be the same payment imported twice or a copy pasted reference. A
 * warning names both payments and proposals so a reviewer can compare them.
 */
@Component
public class DuplicateReferenceRule implements DeterministicRule {
    public static final String CODE = "DUPLICATE_REFERENCE";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Two matched payments share a reference"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (int i = 0; i < ctx.matches().size(); i++) {
            MatchSnapshot a = ctx.matches().get(i);
            for (int j = i + 1; j < ctx.matches().size(); j++) {
                MatchSnapshot b = ctx.matches().get(j);
                for (SnapshotPayment pa : a.payments()) {
                    for (SnapshotPayment pb : b.payments()) {
                        if (pa.id() == pb.id()) continue;
                        List<String> kinds = sharedKeys(pa, pb);
                        if (kinds.isEmpty()) continue;
                        String kind = String.join("+", kinds);
                        String value = describe(pa, kinds);
                        out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, b, pb.id(), null,
                                "with:" + pa.id() + ":" + kind,
                                "Two matched payments share a reference",
                                "payment " + pb.id() + " (proposal " + b.proposalId() + ") and payment " + pa.id()
                                        + " (proposal " + a.proposalId() + ") share " + kind + " '" + value
                                        + "'; check that they are not the same payment or a copy mistake",
                                evidence("kind", kind, "value", value, "paymentId", pb.id(),
                                        "otherPaymentId", pa.id(), "proposalId", b.proposalId(),
                                        "otherProposalId", a.proposalId())));
                    }
                }
            }
        }
        return out;
    }

    private static List<String> sharedKeys(SnapshotPayment a, SnapshotPayment b) {
        List<String> kinds = new ArrayList<>();
        if (sameText(a.utr(), b.utr())) kinds.add("utr");
        if (sameText(a.reference(), b.reference())) kinds.add("reference");
        if (sameText(a.chequeNo(), b.chequeNo()) && a.amount() != null && b.amount() != null
                && a.amount().compareTo(b.amount()) == 0
                && Objects.equals(upper(a.currency()), upper(b.currency()))) {
            kinds.add("chequeNo");
        }
        return kinds;
    }

    private static String describe(SnapshotPayment p, List<String> kinds) {
        for (String k : kinds) {
            String v = switch (k) {
                case "utr" -> p.utr();
                case "reference" -> p.reference();
                default -> p.chequeNo();
            };
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    private static boolean sameText(String a, String b) {
        return a != null && b != null && !a.isBlank() && !b.isBlank() && a.trim().equalsIgnoreCase(b.trim());
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(java.util.Locale.ROOT);
    }
}
