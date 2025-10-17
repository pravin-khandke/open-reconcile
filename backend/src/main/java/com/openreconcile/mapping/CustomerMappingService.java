package com.openreconcile.mapping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.AuditService;
import com.openreconcile.mapping.MappingModels.MappingEntry;
import com.openreconcile.mapping.MappingModels.MappingList;
import com.openreconcile.mapping.MappingModels.SaveMappingRequest;
import com.openreconcile.mapping.MappingModels.SaveMappingResponse;
import com.openreconcile.mapping.MappingModels.SavedMapping;
import com.openreconcile.review.ReviewException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves and resolves MICR and payer alias mappings (see {@link MicrKey} and {@link AliasKey}).
 *
 * <p>A mapping belongs to one customer and one key. Saving a key that is already mapped to the same customer
 * is a no-op, so a reviewer may confirm it again without creating duplicate rows. Saving a key that belongs
 * to another customer is refused with 409 {@code MAPPING_CONFLICT}; the transaction rolls back, so a request
 * that maps both the MICR and the alias saves neither when one of them conflicts. The matching code calls
 * {@link #customerIdForAlias} and {@link #customerIdForMicr} to identify a payment before it looks at names
 * or narration.
 */
@Service
public class CustomerMappingService {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public CustomerMappingService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** The customer mapped to this payer alias, or null when the alias is missing or not mapped. */
    @Transactional(readOnly = true)
    public Long customerIdForAlias(String alias) {
        String key = AliasKey.of(alias);
        if (key == null) return null;
        List<Long> ids = jdbc.queryForList("SELECT customer_id FROM customer_alias WHERE alias_key = ?", Long.class, key);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** The customer mapped to this MICR line, or null when the MICR is missing or not mapped. */
    @Transactional(readOnly = true)
    public Long customerIdForMicr(String micr) {
        String key = MicrKey.of(micr);
        if (key == null) return null;
        List<Long> ids = jdbc.queryForList("SELECT customer_id FROM micr_mapping WHERE micr_key = ?", Long.class, key);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * Saves the mapping choices for the payer and MICR of one payment. {@code actor} is recorded on new rows
     * and in the audit log. Refused with 400 for missing choices or unusable values, 404 for an unknown payment
     * or customer, and 409 when a key already belongs to another customer.
     */
    @Transactional
    public SaveMappingResponse saveForPayment(long paymentId, SaveMappingRequest request, String actor) {
        if (request == null || request.customerId() == null) throw ReviewException.badRequest("customerId is required");
        boolean saveMicr = Boolean.TRUE.equals(request.saveMicr());
        boolean saveAlias = Boolean.TRUE.equals(request.saveAlias());
        if (!saveMicr && !saveAlias) throw ReviewException.badRequest("choose the MICR, the payer alias or both to map");
        long customerId = request.customerId();

        List<Map<String, Object>> payments = jdbc.queryForList("SELECT payer, micr FROM payment WHERE id = ?", paymentId);
        if (payments.isEmpty()) throw ReviewException.notFound("payment " + paymentId + " not found");
        String payer = trimToNull((String) payments.get(0).get("payer"));
        String micr = trimToNull((String) payments.get(0).get("micr"));

        List<String> names = jdbc.queryForList("SELECT name FROM customer WHERE id = ?", String.class, customerId);
        if (names.isEmpty()) throw ReviewException.notFound("customer " + customerId + " not found");
        String customerName = names.get(0);

        String aliasKey = saveAlias ? AliasKey.of(payer) : null;
        if (saveAlias && aliasKey == null) throw ReviewException.badRequest("this payment has no usable payer alias to map");
        String micrKey = saveMicr ? MicrKey.of(micr) : null;
        if (saveMicr && micrKey == null) throw ReviewException.badRequest("this payment has no usable MICR to map");

        List<SavedMapping> saved = new ArrayList<>();
        if (saveAlias) saved.add(saveAlias(paymentId, customerId, customerName, payer, aliasKey, actor));
        if (saveMicr) saved.add(saveMicr(paymentId, customerId, customerName, micr, micrKey, actor));
        return new SaveMappingResponse(paymentId, customerId, customerName, List.copyOf(saved));
    }

    private SavedMapping saveAlias(long paymentId, long customerId, String customerName, String alias, String key,
                                   String actor) {
        int inserted = jdbc.update("INSERT INTO customer_alias(customer_id, alias, alias_key, created_by) VALUES (?, ?, ?, ?)"
                + " ON CONFLICT (alias_key) DO NOTHING", customerId, alias, key, actor);
        Map<String, Object> row = jdbc.queryForMap("SELECT id, customer_id FROM customer_alias WHERE alias_key = ?", key);
        long owner = ((Number) row.get("customer_id")).longValue();
        if (owner != customerId) {
            throw ReviewException.conflict("MAPPING_CONFLICT", "the payer alias \"" + alias
                    + "\" is already mapped to another customer");
        }
        if (inserted > 0) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("customerId", customerId);
            detail.put("customerName", customerName);
            detail.put("alias", alias);
            detail.put("aliasKey", key);
            audit.record(actor, "REVIEW_MAPPING_ALIAS", "payment", String.valueOf(paymentId), json(detail));
        }
        return new SavedMapping(((Number) row.get("id")).longValue(), "ALIAS", alias, key);
    }

    private SavedMapping saveMicr(long paymentId, long customerId, String customerName, String micr, String key,
                                  String actor) {
        int inserted = jdbc.update("INSERT INTO micr_mapping(customer_id, micr_key, micr, created_by) VALUES (?, ?, ?, ?)"
                + " ON CONFLICT (micr_key) DO NOTHING", customerId, key, micr, actor);
        Map<String, Object> row = jdbc.queryForMap("SELECT id, customer_id FROM micr_mapping WHERE micr_key = ?", key);
        long owner = ((Number) row.get("customer_id")).longValue();
        if (owner != customerId) {
            throw ReviewException.conflict("MAPPING_CONFLICT", "the MICR \"" + micr
                    + "\" is already mapped to another customer");
        }
        if (inserted > 0) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("customerId", customerId);
            detail.put("customerName", customerName);
            detail.put("micr", micr);
            detail.put("micrKey", key);
            audit.record(actor, "REVIEW_MAPPING_MICR", "payment", String.valueOf(paymentId), json(detail));
        }
        return new SavedMapping(((Number) row.get("id")).longValue(), "MICR", micr, key);
    }

    /** All saved mappings, newest last, for administration and tests. */
    @Transactional(readOnly = true)
    public MappingList list() {
        List<MappingEntry> aliases = jdbc.query("SELECT a.id, a.customer_id, c.name, a.alias, a.alias_key, a.created_by,"
                        + " a.created_at FROM customer_alias a JOIN customer c ON c.id = a.customer_id ORDER BY a.id",
                (rs, n) -> new MappingEntry(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("name"), "ALIAS",
                        rs.getString("alias"), rs.getString("alias_key"), rs.getString("created_by"), instant(rs.getTimestamp("created_at"))));
        List<MappingEntry> micr = jdbc.query("SELECT m.id, m.customer_id, c.name, m.micr, m.micr_key, m.created_by,"
                        + " m.created_at FROM micr_mapping m JOIN customer c ON c.id = m.customer_id ORDER BY m.id",
                (rs, n) -> new MappingEntry(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("name"), "MICR",
                        rs.getString("micr"), rs.getString("micr_key"), rs.getString("created_by"), instant(rs.getTimestamp("created_at"))));
        return new MappingList(aliases, micr);
    }

    private static java.time.Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
