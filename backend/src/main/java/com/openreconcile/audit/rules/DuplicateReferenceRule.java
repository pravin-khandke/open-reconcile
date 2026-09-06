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
}
