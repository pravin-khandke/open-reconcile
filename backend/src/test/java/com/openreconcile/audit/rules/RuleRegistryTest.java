package com.openreconcile.audit.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.FindingDraft;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleRegistryTest {
    private static DeterministicRule rule(String code) {
        return new DeterministicRule() {
            @Override public String code() { return code; }
            @Override public String title() { return code; }
            @Override public List<FindingDraft> evaluate(AuditContext context) { return List.of(); }
        };
    }

    @Test
    void rules_are_sorted_by_code() {
        RuleRegistry registry = new RuleRegistry(List.of(rule("B_RULE"), rule("A_RULE")));
        assertThat(registry.rules()).extracting(DeterministicRule::code).containsExactly("A_RULE", "B_RULE");
    }

    @Test
    void duplicate_rule_code_is_refused() {
        assertThatThrownBy(() -> new RuleRegistry(List.of(rule("SAME"), rule("SAME"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("duplicate");
    }
}
