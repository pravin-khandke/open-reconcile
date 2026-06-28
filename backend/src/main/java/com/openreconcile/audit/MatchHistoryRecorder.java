package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Writes immutable rows to {@code match_history}. Every proposal and every decision on a match calls
 * this recorder in the same transaction as the change, so the history contains exactly what the matching
 * job and reviewers did, including proposals that were later refreshed, unlinked or marked unmatched.
 *
 * <p>A row stores a self-contained snapshot (payments, invoices including customer names and remaining,
 * allocations, evidence, settings and any extra facts of the event) as JSONB, plus columns for filtering.
 * Lookup tables {@code match_history_payment} and {@code match_history_invoice} point from history rows
 * to payment and invoice ids. The history is append only: nothing updates or deletes a row.
 */
@Component
public class MatchHistoryRecorder {
    private static final ObjectMapper JSON = new ObjectMapper();
}
