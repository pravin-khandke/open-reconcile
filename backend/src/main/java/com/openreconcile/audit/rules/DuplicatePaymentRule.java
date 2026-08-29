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
}
