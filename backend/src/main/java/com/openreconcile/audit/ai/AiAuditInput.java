package com.openreconcile.audit.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.util.List;

/**
 * Builds the compact JSON the AI audit reads. Only facts needed to judge a match are included and long
 * narrations are shortened, which keeps the prompt small and the per-run cost predictable. The model
 * never sees bank files, check images or secrets, only this summary of already stored matches.
 */
public final class AiAuditInput {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_NARRATION = 300;

    private AiAuditInput() {}

    public static String json(List<MatchSnapshot> records) {
        ArrayNode root = JSON.createArrayNode();
        for (MatchSnapshot m : records) root.add(node(m));
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("AI audit input could not be written", e);
        }
    }
}
