package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;

/** One history row including its full immutable snapshot. */
public record HistoryDetail(HistoryView summary, JsonNode payload) {}
