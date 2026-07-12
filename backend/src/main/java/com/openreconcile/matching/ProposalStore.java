package com.openreconcile.matching;

import com.openreconcile.audit.MatchEvent;
import com.openreconcile.audit.MatchHistoryRecorder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores match proposals (tables {@code proposal}, {@code proposal_payment} and the {@code proposal_id}
 * column of {@code allocation}, migration V12).
 *
 * <ul>
 *   <li>{@link #save} claims every payment of the proposal with {@code UPDATE ... WHERE status = 'NEW'},
 *       so a payment is in only one active proposal and one that a reviewer already decided is never
 *       touched. If any payment cannot be claimed the whole save is refused (ProposalConflictException)
 *       and the caller's transaction rolls back. Allocations are stored with status PROPOSED and are
 *       checked against the current remaining of the invoice. The invoice itself is not changed.</li>
 *   <li><b>Contested invoices.</b> Two payments may be proposed to the same invoice. They compete, each
 *       allocation is capped by the remaining at proposal time and both proposals get {@code contested =
 *       true} plus a "contested: ..." evidence line. Flags are rebuilt whenever a proposal is added or
 *       removed, so they never go stale.</li>
 *   <li><b>Staleness.</b> Each proposal stores a fingerprint (SHA-256) of the amount and currency of its
 *       payments and the allocation and current remaining of its invoices. {@link #refreshStale()} removes
 *       a proposal only when that fingerprint changed, and only if the reviewer has not edited it and all
 *       its payments are still PROPOSED. Its payments go back to NEW so the job proposes them again. New
 *       invoices that arrive later do not make an existing proposal stale.</li>
 * </ul>
 *
 * <p><b>Contract for confirming (Task 12).</b> Approving a payment must, in one transaction, lock the
 * payment rows ({@code SELECT ... FOR UPDATE}), check they are still PROPOSED, set the payment status and flip
 * the status of the allocations of the proposal away from PROPOSED. The refresh locks the same rows and
 * refuses to delete a proposal whose payments are not all PROPOSED or any of whose allocations left PROPOSED.
 * Since V13 the allocation foreign key is ON DELETE RESTRICT, so a proposal with confirmed allocations cannot
 * be deleted by mistake either.
 *
 * <p><b>Lock order.</b> Every writer that locks several payment rows locks them in ascending id order
 * ({@code SELECT ... WHERE id = ANY(?) ORDER BY id FOR UPDATE}), and locks invoice rows only after the
 * payments, also in ascending id order. Two writers that share payments therefore queue instead of deadlocking. Proposal rows are locked after the invoices, also ascending ({@code refreshContested}), and {@code save} locks its payments ascending before it claims them.
 */
@Component
public class ProposalStore {
    private static final Logger log = LoggerFactory.getLogger(ProposalStore.class);
    static final String PROPOSED = "PROPOSED";
    private static final String CONTESTED_PREFIX = "contested: ";
    private static final int CHUNK = 500;

    public static class ProposalConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ProposalConflictException(String message) {
            super(message);
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final MatchHistoryRecorder history;

    public ProposalStore(JdbcTemplate jdbc, TransactionTemplate tx, MatchHistoryRecorder history) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.history = history;
    }

    /** Saves the proposal and sets its payments to PROPOSED. Returns the proposal id. */
    @Transactional
    public long save(MatchProposal p) {
        Long[] paymentIds = p.paymentIds().toArray(new Long[0]);
        // lock the payment rows in ascending id order first, so two writers on the same payments queue up
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT id FROM payment WHERE id = ANY(?) ORDER BY id FOR UPDATE");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds));
            return ps;
        }, rs -> { });
        int claimed = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "UPDATE payment SET status = 'PROPOSED', version = version + 1 WHERE id = ANY(?) AND status = 'NEW' AND proposable");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds));
            return ps;
        });
        if (claimed != paymentIds.length) {
            throw new ProposalConflictException("a payment of the proposal is not NEW any more: " + p.paymentIds());
        }
        Map<Long, BigDecimal> perInvoice = new TreeMap<>();
        for (MatchProposal.ProposedAllocation a : p.allocations()) perInvoice.merge(a.invoiceId(), a.amount(), BigDecimal::add);
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            List<BigDecimal> remaining = jdbc.queryForList(
                    "SELECT remaining FROM invoice WHERE id = ? FOR SHARE", BigDecimal.class, e.getKey());
            if (remaining.isEmpty() || e.getValue().compareTo(remaining.get(0)) > 0) {
                throw new ProposalConflictException("allocation to invoice " + e.getKey() + " is above its remaining");
            }
        }
        BigDecimal confidence = BigDecimal.valueOf(p.confidence()).setScale(4, RoundingMode.HALF_EVEN);
        long id = jdbc.queryForObject(
                "INSERT INTO proposal(match_case, difference, confidence, warning, evidence, fingerprint)"
                        + " VALUES (?, ?, ?, ?, ?, 'pending') RETURNING id", Long.class,
                p.matchCase().name(), p.difference(), confidence, p.warning(), String.join("\n", p.evidence()));
        for (Long paymentId : p.paymentIds()) {
            jdbc.update("INSERT INTO proposal_payment(proposal_id, payment_id) VALUES (?, ?)", id, paymentId);
        }
        for (MatchProposal.ProposedAllocation a : p.allocations()) {
            jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status, proposal_id)"
                    + " VALUES (?, ?, ?, ?, ?)", a.paymentId(), a.invoiceId(), a.amount(), PROPOSED, id);
        }
        jdbc.update("UPDATE proposal SET fingerprint = ? WHERE id = ?", fingerprints(List.of(id)).get(id), id);
        refreshContested(perInvoice.keySet());
        history.record(id, MatchEvent.PROPOSED, "system", "MATCHING_JOB", Map.of());
        return id;
    }

    /**
     * Removes the stale proposals that nobody has edited and returns their payments to NEW. Each proposal is
     * handled in its own transaction. Returns how many were removed.
     */
    public int refreshStale() {
        List<Long> candidates = jdbc.queryForList(
                "SELECT pr.id FROM proposal pr WHERE NOT pr.edited"
                        + " AND EXISTS (SELECT 1 FROM proposal_payment x WHERE x.proposal_id = pr.id)"
                        + " AND NOT EXISTS (SELECT 1 FROM proposal_payment pp JOIN payment pay ON pay.id = pp.payment_id"
                        + "  WHERE pp.proposal_id = pr.id AND pay.status <> 'PROPOSED') ORDER BY pr.id", Long.class);
        int removed = 0;
        for (int from = 0; from < candidates.size(); from += CHUNK) {
            List<Long> chunk = candidates.subList(from, Math.min(candidates.size(), from + CHUNK));
            Map<Long, String> now = fingerprints(chunk);
            Map<Long, String> stored = storedFingerprints(chunk);
            for (Long id : chunk) {
                if (stored.get(id) != null && stored.get(id).equals(now.get(id))) continue;
                try {
                    Boolean done = tx.execute(s -> revert(id, s));
                    if (Boolean.TRUE.equals(done)) removed++;
                } catch (RuntimeException e) {
                    log.error("could not refresh proposal {}", id, e);
                }
            }
        }
        return removed;
    }

    /**
     * Removes one stale proposal and returns its payments to NEW. It locks the payment rows first and does
     * nothing (and says so in the log) unless every payment is still PROPOSED. The proposal is deleted only
     * when no allocation of it has left PROPOSED and it is not edited. Otherwise the transaction is rolled
     * back, so nothing a reviewer confirmed can be lost.
     */
    boolean revert(long proposalId, TransactionStatus txStatus) {
        List<Long> paymentIds = jdbc.queryForList("SELECT payment_id FROM proposal_payment WHERE proposal_id = ?", Long.class, proposalId);
        List<String> statuses = jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT status FROM payment WHERE id = ANY(?) ORDER BY id FOR UPDATE");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds.toArray(new Long[0])));
            return ps;
        }, (rs, n) -> rs.getString(1));
        if (statuses.size() != paymentIds.size() || !statuses.stream().allMatch(PROPOSED::equals)) {
            log.warn("proposal {} not refreshed: payments {} are no longer all PROPOSED ({})", proposalId, paymentIds, statuses);
            return false;
        }
        List<Long> invoiceIds = jdbc.queryForList("SELECT DISTINCT invoice_id FROM allocation WHERE proposal_id = ?", Long.class, proposalId);
        history.record(proposalId, MatchEvent.EXPIRED, "system", "MATCHING_JOB", Map.of("reason", "stale fingerprint"));
        jdbc.update("DELETE FROM allocation WHERE proposal_id = ? AND status = 'PROPOSED'", proposalId);
        int deleted = jdbc.update("DELETE FROM proposal WHERE id = ? AND NOT edited"
                + " AND NOT EXISTS (SELECT 1 FROM allocation WHERE proposal_id = ?)", proposalId, proposalId);
        if (deleted == 0) {
            txStatus.setRollbackOnly();   // undo the allocation delete: a reviewer edited or confirmed it
            log.warn("proposal {} not refreshed: edited or has confirmed allocations", proposalId);
            return false;
        }
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "UPDATE payment SET status = 'NEW', version = version + 1 WHERE id = ANY(?) AND status = 'PROPOSED'");
            ps.setArray(1, con.createArrayOf("bigint", paymentIds.toArray(new Long[0])));
            return ps;
        });
        refreshContested(invoiceIds);
        return true;
    }

    /** Recomputes the fingerprint of a proposal after a reviewer changed it. Call inside the caller's transaction. */
    public void refreshFingerprint(long proposalId) {
        String fp = fingerprints(List.of(proposalId)).get(proposalId);
        if (fp != null) jdbc.update("UPDATE proposal SET fingerprint = ? WHERE id = ?", fp, proposalId);
    }

    private Map<Long, String> storedFingerprints(Collection<Long> ids) {
        Map<Long, String> out = new LinkedHashMap<>();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT id, fingerprint FROM proposal WHERE id = ANY(?)");
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray(new Long[0])));
            return ps;
        }, rs -> {
            out.put(rs.getLong(1), rs.getString(2));
        });
        return out;
    }

    /** SHA-256 over the payments and invoices a proposal rests on. Same code at save time and at refresh time. */
    Map<Long, String> fingerprints(Collection<Long> proposalIds) {
        Map<Long, StringBuilder> text = new LinkedHashMap<>();
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "SELECT pp.proposal_id, pay.id, pay.amount, pay.currency, a.invoice_id, a.amount, i.remaining"
                            + " FROM proposal_payment pp JOIN payment pay ON pay.id = pp.payment_id"
                            + " LEFT JOIN allocation a ON a.proposal_id = pp.proposal_id AND a.payment_id = pay.id"
                            + " LEFT JOIN invoice i ON i.id = a.invoice_id"
                            + " WHERE pp.proposal_id = ANY(?) ORDER BY pp.proposal_id, pay.id, a.invoice_id");
            ps.setArray(1, con.createArrayOf("bigint", proposalIds.toArray(new Long[0])));
            return ps;
        }, rs -> {
            StringBuilder sb = text.computeIfAbsent(rs.getLong(1), k -> new StringBuilder());
            sb.append(rs.getLong(2)).append(':').append(plain(rs.getBigDecimal(3))).append(':').append(rs.getString(4))
                    .append(':').append(rs.getLong(5)).append(':').append(plain(rs.getBigDecimal(6)))
                    .append(':').append(plain(rs.getBigDecimal(7))).append(';');
        });
        Map<Long, String> out = new LinkedHashMap<>();
        for (Map.Entry<Long, StringBuilder> e : text.entrySet()) out.put(e.getKey(), sha256(e.getValue().toString()));
        return out;
    }

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.setScale(MinorUnits.SCALE, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Rebuilds the contested flag and evidence line of every proposal that allocates to one of these invoices.
     * Only PROPOSED allocations count. A proposal that shares no invoice with another one is not contested.
     */
    public void refreshContested(Collection<Long> invoiceIds) {
        if (invoiceIds.isEmpty()) return;
        Long[] ids = invoiceIds.toArray(new Long[0]);
        Set<Long> affected = new LinkedHashSet<>(jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "SELECT DISTINCT proposal_id FROM allocation WHERE invoice_id = ANY(?) AND status = 'PROPOSED' AND proposal_id IS NOT NULL ORDER BY proposal_id");
            ps.setArray(1, con.createArrayOf("bigint", ids));
            return ps;
        }, (rs, n) -> rs.getLong(1)));
        if (affected.isEmpty()) return;
        // lock the proposal rows in ascending id order before updating them, like every other writer
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT id FROM proposal WHERE id = ANY(?) ORDER BY id FOR UPDATE");
            ps.setArray(1, con.createArrayOf("bigint", affected.toArray(new Long[0])));
            return ps;
        }, rs -> { });
        Map<Long, Set<String>> lines = new LinkedHashMap<>();
        for (Long id : affected) lines.put(id, new TreeSet<>());
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "SELECT a1.proposal_id, a1.invoice_id, a2.payment_id FROM allocation a1"
                            + " JOIN allocation a2 ON a2.invoice_id = a1.invoice_id AND a2.proposal_id <> a1.proposal_id"
                            + " WHERE a1.proposal_id = ANY(?) AND a1.status = 'PROPOSED' AND a2.status = 'PROPOSED'");
            ps.setArray(1, con.createArrayOf("bigint", affected.toArray(new Long[0])));
            return ps;
        }, rs -> {
            lines.get(rs.getLong(1)).add(CONTESTED_PREFIX + "invoice " + rs.getLong(2)
                    + " is also proposed to payment " + rs.getLong(3));
        });
        for (Map.Entry<Long, Set<String>> e : lines.entrySet()) {
            String evidence = jdbc.queryForObject("SELECT evidence FROM proposal WHERE id = ?", String.class, e.getKey());
            List<String> kept = new ArrayList<>();
            for (String line : evidence.split("\n")) {
                if (!line.isEmpty() && !line.startsWith(CONTESTED_PREFIX)) kept.add(line);
            }
            kept.addAll(e.getValue());
            jdbc.update("UPDATE proposal SET contested = ?, evidence = ? WHERE id = ?",
                    !e.getValue().isEmpty(), String.join("\n", kept), e.getKey());
        }
    }
}
