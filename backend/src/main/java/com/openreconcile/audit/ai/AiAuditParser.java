package com.openreconcile.audit.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates the model's audit answer against the matches it was shown. A finding that points at an id
 * not present in the input is dropped (the model may not invent payments), severity and rule codes are
 * normalized, text lengths are capped and duplicates are removed. The output always has source AI.
 */
public final class AiAuditParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_FINDINGS = 20;
    private static final int MAX_TITLE = 255;
    private static final int MAX_DETAIL = 2000;

    private AiAuditParser() {}
}
