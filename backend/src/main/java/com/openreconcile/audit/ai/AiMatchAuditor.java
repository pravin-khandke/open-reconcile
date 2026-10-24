package com.openreconcile.audit.ai;

import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.util.List;

/** Optional second audit pass that asks a model for suspicious matches. It never changes a match. */
public interface AiMatchAuditor {
    /**
     * Reviews the matches and returns findings with source AI. Throws when the model cannot be reached
     * or its answer cannot be used; the caller records the failure on the run.
     */
    List<FindingDraft> audit(List<MatchSnapshot> records);
}
