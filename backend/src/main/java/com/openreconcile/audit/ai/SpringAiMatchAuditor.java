package com.openreconcile.audit.ai;

import com.openreconcile.ai.AiAvailability;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.ai.SpringAiGateway;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.util.List;
import org.springframework.stereotype.Component;

/** Calls the configured Spring AI chat model with the match summary and validates its JSON findings. */
@Component
public class SpringAiMatchAuditor implements AiMatchAuditor {
    private final AiAvailability availability;
    private final SpringAiGateway gateway;

    public SpringAiMatchAuditor(AiAvailability availability, SpringAiGateway gateway) {
        this.availability = availability;
        this.gateway = gateway;
    }

    @Override
    public List<FindingDraft> audit(List<MatchSnapshot> records) {
        String reason = availability.unavailableReason();
        if (reason != null) throw new AiCallException("AI audit not available: " + reason);
        if (records.isEmpty()) return List.of();
        String answer = gateway.completeText(AiAuditPrompt.SYSTEM, AiAuditPrompt.user(AiAuditInput.json(records)));
        return AiAuditParser.parse(answer, records);
    }
}
