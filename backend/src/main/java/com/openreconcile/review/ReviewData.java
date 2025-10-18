package com.openreconcile.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.AuditService;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Plain SQL helpers of the review: reading and locking payments, rows of invoices, audit rows and the
 * version of a payment.
 *
 * <p><b>Lock order.</b> Every review change locks, inside its one transaction, first the payment rows of
 * the payment and of all payments that share its proposal, in ascending id order, and then the invoice rows
 * it touches, also in ascending id order. That is the order {@code ProposalStore} documents, so reviewers and
 * the matching job queue up instead of deadlocking. A payment row that is locked is read after the lock, so
 * the status, version and amounts checked afterwards are current.
 */
@Component
class ReviewData {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** One payment row as read from the database. */
    record PaymentRow(long id, String source, BigDecimal amount, String currency, LocalDate date, String payer,
                      String utr, String chequeNo, String reference, String narration, String status,
                      boolean returnEntry, boolean proposable, boolean needsManualEntry, String ocrConfidence,
                      Integer sourcePage, long version, String approvedBy, Instant approvedAt,
                      boolean unmatchedByDecision, String unmatchedReason, String micr) {}

    /** The payments of one proposal (or one payment alone), all locked, and the proposal they share. */
    record Group(long paymentId, Long proposalId, TreeMap<Long, PaymentRow> payments) {
        PaymentRow self() {
            return payments.get(paymentId);
        }

        boolean shared() {
            return payments.size() > 1;
        }
    }

    record InvoiceRow(long id, long customerId, String number, BigDecimal amount, String currency, BigDecimal remaining) {}

    private static final String PAYMENT_COLUMNS = "id, source, amount, currency, date, payer, utr, cheque_no, reference,"
            + " narration, status, return_entry, proposable, needs_manual_entry, ocr_confidence::text, source_page,"
            + " version, approved_by, approved_at, unmatched_by_decision, unmatched_reason, micr";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    ReviewData(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    private static PaymentRow map(ResultSet rs) throws SQLException {
        java.sql.Timestamp at = rs.getTimestamp("approved_at");
        int page = rs.getInt("source_page");
        return new PaymentRow(rs.getLong("id"), rs.getString("source"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getObject("date", LocalDate.class), rs.getString("payer"), rs.getString("utr"), rs.getString("cheque_no"),
                rs.getString("reference"), rs.getString("narration"), rs.getString("status"), rs.getBoolean("return_entry"),
                rs.getBoolean("proposable"), rs.getBoolean("needs_manual_entry"), rs.getString("ocr_confidence"),
                rs.wasNull() ? null : page, rs.getLong("version"), rs.getString("approved_by"),
                at == null ? null : at.toInstant(), rs.getBoolean("unmatched_by_decision"), rs.getString("unmatched_reason"),
                rs.getString("micr"));
    }

    PaymentRow read(long id) {
        List<PaymentRow> rows = jdbc.query("SELECT " + PAYMENT_COLUMNS + " FROM payment WHERE id = ?",
                (rs, n) -> map(rs), id);
        if (rows.isEmpty()) throw ReviewException.notFound("payment " + id + " not found");
        return rows.get(0);
    }

    /**
     * Locks the payment and every other payment of its proposal, ascending by id, and returns them. If the
     * proposal changed between looking and locking (the matching job replaced it) the call is refused.
     */
    Group lock(long paymentId) {
        read(paymentId);   // 404 for an unknown id
        Long proposalId = proposalOf(paymentId);
        List<Long> ids = proposalId == null ? List.of(paymentId)
                : jdbc.queryForList("SELECT payment_id FROM proposal_payment WHERE proposal_id = ? ORDER BY payment_id", Long.class, proposalId);
        TreeMap<Long, PaymentRow> rows = new TreeMap<>();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "SELECT " + PAYMENT_COLUMNS + " FROM payment WHERE id = ANY(?) ORDER BY id FOR UPDATE");
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray(new Long[0])));
            return ps;
        }, rs -> {
            PaymentRow r = map(rs);
            rows.put(r.id(), r);
        });
        if (!rows.containsKey(paymentId)) throw ReviewException.notFound("payment " + paymentId + " not found");
        boolean same = Objects.equals(proposalOf(paymentId), proposalId);
        if (same && proposalId != null) {
            same = ids.equals(jdbc.queryForList("SELECT payment_id FROM proposal_payment WHERE proposal_id = ? ORDER BY payment_id", Long.class, proposalId));
        }
        if (!same) {
            throw ReviewException.conflict("CHANGED", "the proposal of payment " + paymentId + " changed, reload and try again");
        }
        return new Group(paymentId, proposalId, rows);
    }

    Long proposalOf(long paymentId) {
        List<Long> l = jdbc.queryForList("SELECT proposal_id FROM proposal_payment WHERE payment_id = ?", Long.class, paymentId);
        return l.isEmpty() ? null : l.get(0);
    }

    /** Locks invoices ascending by id and returns them by id. A missing invoice is simply absent. */
    TreeMap<Long, InvoiceRow> lockInvoices(Collection<Long> ids) {
        TreeMap<Long, InvoiceRow> out = new TreeMap<>();
        if (ids.isEmpty()) return out;
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT id, customer_id, number, amount, currency, remaining"
                    + " FROM invoice WHERE id = ANY(?) ORDER BY id FOR UPDATE");
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray(new Long[0])));
            return ps;
        }, rs -> {
            out.put(rs.getLong(1), new InvoiceRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4),
                    rs.getString(5), rs.getBigDecimal(6)));
        });
        return out;
    }

    /** Refuses a change without a version (400) or when the version is not the current one (409). */
    static void checkVersion(PaymentRow row, Long expected) {
        if (expected == null) throw ReviewException.badRequest("version is required, send the version you last saw");
        if (expected != row.version()) {
            throw ReviewException.conflict("VERSION_CONFLICT", "payment " + row.id() + " was changed by someone else"
                    + " (your version " + expected + ", current " + row.version() + "), reload it");
        }
    }

    /** Runs a query whose only parameter is a bigint array, for example {@code ... WHERE payment_id = ANY(?)}. */
    void queryIds(String sql, Collection<Long> ids, org.springframework.jdbc.core.RowCallbackHandler handler) {
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray(new Long[0])));
            return ps;
        }, handler);
    }

    int updateIds(String sql, Collection<Long> ids) {
        return jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray(new Long[0])));
            return ps;
        });
    }

    void bump(Collection<Long> paymentIds) {
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("UPDATE payment SET version = version + 1 WHERE id = ANY(?)");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds.toArray(new Long[0])));
            return ps;
        });
    }

    /** Deletes a proposal with its PROPOSED allocations and sets the given payments to NEW. Rows must be locked. */
    List<Long> dropProposal(long proposalId, Collection<Long> paymentIds) {
        List<Long> invoices = jdbc.queryForList("SELECT DISTINCT invoice_id FROM allocation WHERE proposal_id = ? ORDER BY invoice_id", Long.class, proposalId);
        jdbc.update("DELETE FROM allocation WHERE proposal_id = ? AND status = 'PROPOSED'", proposalId);
        Integer left = jdbc.queryForObject("SELECT count(*) FROM allocation WHERE proposal_id = ?", Integer.class, proposalId);
        if (left != null && left > 0) {
            throw ReviewException.conflict("INCONSISTENT", "proposal " + proposalId + " still has confirmed allocations and is not removed");
        }
        jdbc.update("DELETE FROM proposal_payment WHERE proposal_id = ?", proposalId);
        if (jdbc.update("DELETE FROM proposal WHERE id = ?", proposalId) != 1) {
            throw ReviewException.conflict("CHANGED", "proposal " + proposalId + " was removed by someone else");
        }
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("UPDATE payment SET status = 'NEW' WHERE id = ANY(?)");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds.toArray(new Long[0])));
            return ps;
        });
        return invoices;
    }

    // ---- audit and JSON -------------------------------------------------------------------------

    static Map<String, Object> change(Object oldValue, Object newValue) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("old", oldValue == null ? null : oldValue.toString());
        m.put("new", newValue == null ? null : newValue.toString());
        return m;
    }

    /** Adds {field: {old, new}} when the values differ (money is compared by value, not by scale). */
    static void diff(Map<String, Object> changes, String field, Object oldValue, Object newValue) {
        boolean same = oldValue instanceof BigDecimal a && newValue instanceof BigDecimal b
                ? a.compareTo(b) == 0 : Objects.equals(oldValue, newValue);
        if (!same) changes.put(field, change(oldValue, newValue));
    }

    void audit(String actor, String action, long paymentId, Map<String, Object> detail) {
        audit.record(actor, action, "payment", String.valueOf(paymentId), toJson(detail));
    }

    void auditInvoice(String actor, String action, long invoiceId, Map<String, Object> detail) {
        audit.record(actor, action, "invoice", String.valueOf(invoiceId), toJson(detail));
    }

    static String toJson(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- OCR confidence JSON ----------------------------------------------------------------------

    static List<String> stringList(String ocrJson, String field) {
        List<String> out = new ArrayList<>();
        if (ocrJson == null) return out;
        try {
            JsonNode n = JSON.readTree(ocrJson).path(field);
            if (n.isArray()) n.forEach(x -> out.add(x.asText()));
        } catch (JsonProcessingException e) {
            // an unreadable value is treated as having no flags
        }
        return out;
    }

    static Map<String, Double> confidenceMap(String ocrJson) {
        Map<String, Double> out = new TreeMap<>();
        if (ocrJson == null) return out;
        try {
            JsonNode n = JSON.readTree(ocrJson).path("confidence");
            n.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asDouble()));
        } catch (JsonProcessingException e) {
            // ignore
        }
        return out;
    }

    /** The OCR JSON with these fields moved from "low" to "manual" (a reviewer typed them in). */
    static String markManual(String ocrJson, Collection<String> fields) {
        try {
            com.fasterxml.jackson.databind.node.ObjectNode root = ocrJson == null ? JSON.createObjectNode()
                    : (JSON.readTree(ocrJson) instanceof com.fasterxml.jackson.databind.node.ObjectNode o ? o : JSON.createObjectNode());
            List<String> low = stringList(ocrJson, "low");
            List<String> manual = stringList(ocrJson, "manual");
            for (String f : fields) {
                low.remove(f);
                if (!manual.contains(f)) manual.add(f);
            }
            java.util.Collections.sort(manual);
            root.set("low", JSON.valueToTree(low));
            root.set("manual", JSON.valueToTree(manual));
            return JSON.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
