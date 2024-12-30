package com.openreconcile.matching;

import com.openreconcile.domain.Invoice;
import java.util.List;

/** A candidate invoice, its score in 0..1 and the stages that found it (in stage order). */
public record ScoredInvoice(Invoice invoice, double score, List<MatchReason> reasons) {}
