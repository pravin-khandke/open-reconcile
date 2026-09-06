package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleTestSupport.evaluate;
import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.TestSnapshots;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DuplicateReferenceRuleTest {
    private final DuplicateReferenceRule rule = new DuplicateReferenceRule();
}
