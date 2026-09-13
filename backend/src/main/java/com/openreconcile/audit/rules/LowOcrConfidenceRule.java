package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * A check read by OCR with fields below the confidence threshold must be checked by a person before
 * approval. Approval records an acknowledgement; without one the finding is critical for an approved
 * match and a warning for a pending proposal.
 */
@Component
public class LowOcrConfidenceRule implements DeterministicRule {
    public static final String CODE = "LOW_OCR_CONFIDENCE";
}
