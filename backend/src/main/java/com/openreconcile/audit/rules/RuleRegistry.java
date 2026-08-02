package com.openreconcile.audit.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Holds every {@link DeterministicRule} bean, sorted by code. The registry refuses two rules with the
 * same code at startup so a rule cannot silently shadow another one.
 */
@Component
public class RuleRegistry {
    private final List<DeterministicRule> rules;

    public RuleRegistry(List<DeterministicRule> discovered) {
        List<DeterministicRule> sorted = new ArrayList<>(discovered);
        sorted.sort(Comparator.comparing(DeterministicRule::code));
        Set<String> seen = new LinkedHashSet<>();
        for (DeterministicRule r : sorted) {
            if (!seen.add(r.code())) {
                throw new IllegalStateException("duplicate deterministic audit rule code: " + r.code());
            }
        }
        this.rules = List.copyOf(sorted);
    }

    public List<DeterministicRule> rules() {
        return rules;
    }

    public int size() {
        return rules.size();
    }
}
