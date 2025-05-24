package com.openreconcile.export;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.OutputProfileService;
import com.openreconcile.profile.ProfileFormat;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Exports approved payments to a file in the OUTBOUND_PATH folder. Nothing is exported until a person approved it:
 * only payments with status APPROVED are picked, one row for every CONFIRMED allocation (a payment with three
 * allocations is three rows). An overpayment exports only its allocated amount: the unallocated difference is
 * not a row. A payment cannot be approved without allocations (approve refuses it), and one without a CONFIRMED
 * allocation is not picked.
 *
 * <p><b>One transaction.</b> The payment rows are locked {@code ORDER BY id FOR UPDATE} and the APPROVED check is
 * part of the same statement, so it is verified under the lock: a concurrent export waits, then no longer sees
 * the payments (they are EXPORTED) and returns an empty result. Then the batch row is inserted, the file is
 * written to a hidden temp file in the outbound folder (fsync), the payments are set to EXPORTED (version + 1,
 * exported_at, exported_by), the batch rows and the audit entry are written and, as the last step before the
 * commit, the temp file is moved to its final name atomically, so the ERP never sees a partial file. Export never
 * changes invoices, so the lock order of the review (payments ascending, then invoices ascending) still holds.
 *
 * <p><b>Failure.</b> Any failure before the commit rolls the database back and deletes the temp file. If the
 * commit itself fails after the move (the narrow window where the final file exists but the batch does not), the
 * file is deleted again. A crash of the JVM in exactly that window can leave a file without a batch: the batch id
 * in the file name is then not in {@code export_batch} and the payments are still APPROVED, so a new export
 * writes a new file. The ERP pickup must ignore names starting with a dot and ending in {@code .tmp}.
 *
 * <p><b>Re-export</b> writes the rows of an earlier batch again to a new file with the given profile. Statuses and
 * versions do not change (EXPORTED payments cannot be reopened, so the CONFIRMED allocations are the same). The
 * audit entry carries {@code reExport=true} and the original batch id.
 */
@Service
public class ExportService {
    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private static final String ROWS_SQL = "SELECT p.id, p.date, coalesce(nullif(btrim(p.reference), ''), nullif(btrim(p.utr), ''),"
            + " nullif(btrim(p.cheque_no), '')) AS ref, p.payer, c.external_ref, c.name AS customer_name, i.number,"
            + " a.amount AS applied, p.amount AS paid, p.currency, pr.match_case"
            + " FROM allocation a JOIN payment p ON p.id = a.payment_id JOIN invoice i ON i.id = a.invoice_id"
            + " JOIN customer c ON c.id = i.customer_id"
            + " LEFT JOIN proposal_payment pp ON pp.payment_id = p.id LEFT JOIN proposal pr ON pr.id = pp.proposal_id"
            + " WHERE p.id = ANY(?) AND a.status = 'CONFIRMED' ORDER BY p.date, p.id, a.id";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SettingsService settings;
    private final OutputProfileService profiles;
    private final AuditService audit;

    public ExportService(JdbcTemplate jdbc, PlatformTransactionManager tm, SettingsService settings,
                         OutputProfileService profiles, AuditService audit) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.settings = settings;
        this.profiles = profiles;
        this.audit = audit;
    }

    /** Exports every APPROVED payment with the given profile. {@code actor} is the user name for the audit. */
    public ExportResult export(Long outputProfileId, String actor) {
        return run(outputProfileId, null, actor);
    }

    /** Writes the rows of an earlier batch again to a new file. 404 when the batch does not exist. */
    public ExportResult reExport(Long outputProfileId, Long batchId, String actor) {
        if (batchId == null) throw ExportException.badRequest("batch id is required");
        return run(outputProfileId, batchId, actor);
    }

    private ExportResult run(Long profileId, Long reExportOf, String actor) {
        OutputProfile profile = profileId == null ? null : profiles.findById(profileId).orElse(null);
        if (profile == null) throw ExportException.notFound("the output profile does not exist");
        try {
            profiles.validate(profile);
        } catch (IllegalArgumentException e) {
            throw ExportException.badRequest(e.getMessage());
        }
        Path dir = outboundDir();
        AtomicReference<Path> tmp = new AtomicReference<>();
        AtomicReference<Path> target = new AtomicReference<>();
        try {
            return tx.execute(st -> inTransaction(profile, reExportOf, actor, dir, tmp, target));
        } catch (RuntimeException e) {
            deleteQuietly(tmp.get());
            deleteQuietly(target.get());
            if (e instanceof ExportException ee) throw ee;
            log.error("export failed and was rolled back", e);
            throw ExportException.failed("the export failed and was rolled back: no payment was marked exported and no file was left", e);
        }
    }

    private ExportResult inTransaction(OutputProfile profile, Long reExportOf, String actor, Path dir,
                                       AtomicReference<Path> tmpRef, AtomicReference<Path> targetRef) {
        List<Long> ids = reExportOf == null ? lockApproved() : lockBatchPayments(reExportOf);
        if (ids.isEmpty()) return ExportResult.empty("there are no approved payments to export");
        List<ExportRow> rows = loadRows(ids);
        if (rows.isEmpty()) return ExportResult.empty("there are no approved payments to export");

        long batchId = jdbc.queryForObject("INSERT INTO export_batch(profile_id, file_name, row_count, payment_count, created_by, re_export,"
                + " source_batch_id) VALUES (?, '', ?, ?, ?, ?, ?) RETURNING id", Long.class,
                profile.getId(), rows.size(), ids.size(), actor, reExportOf != null, reExportOf);
        String fileName = slug(profile.getName()) + "_" + LocalDateTime.now(ZoneOffset.UTC).format(STAMP) + "_" + batchId
                + "." + profile.getFormat().name().toLowerCase(Locale.ROOT);
        Path target = dir.resolve(fileName);
        if (!target.getParent().equals(dir)) throw ExportException.failed("the file name is not valid", null);
        try {
            Path tmp = Files.createTempFile(dir, ".export-", ".tmp");
            tmpRef.set(tmp);
            try (FileOutputStream fos = new FileOutputStream(tmp.toFile())) {
                OutputStream out = fos;
                if (profile.getFormat() == ProfileFormat.CSV) CsvWriter.write(profile, rows, out);
                else XlsWriter.write(profile, rows, out);
                fos.flush();
                fos.getFD().sync();
            }
            jdbc.update("UPDATE export_batch SET file_name = ? WHERE id = ?", fileName, batchId);
            if (reExportOf == null) {
                int n = jdbc.update("UPDATE payment SET status = 'EXPORTED', exported_at = now(), exported_by = ?, version = version + 1"
                        + " WHERE id = ANY(?) AND status = 'APPROVED'", ps -> {
                            ps.setString(1, actor);
                            ps.setArray(2, ps.getConnection().createArrayOf("bigint", ids.toArray()));
                        });
                if (n != ids.size()) throw ExportException.failed("a payment changed during the export, nothing was exported", null);
            }
            jdbc.update("INSERT INTO export_batch_payment(batch_id, payment_id) SELECT ?, unnest(?)", ps -> {
                ps.setLong(1, batchId);
                ps.setArray(2, ps.getConnection().createArrayOf("bigint", ids.toArray()));
            });
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("batchId", batchId);
            d.put("profileId", profile.getId());
            d.put("file", fileName);
            d.put("rows", rows.size());
            d.put("payments", ids.size());
            d.put("reExport", reExportOf != null);
            d.put("originalBatchId", reExportOf);
            audit.record(actor, "EXPORT", "export_batch", String.valueOf(batchId), json(d));
            // last step before the commit: the file appears under its final name in one atomic move
            targetRef.set(target);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                throw ExportException.failed("the outbound folder does not support atomic moves", e);
            }
            tmpRef.set(null);
        } catch (IOException e) {
            throw ExportException.failed("the export file could not be written to the outbound folder", e);
        }
        return new ExportResult(target, batchId, rows.size(), ids.size(),
                (reExportOf == null ? "exported " : "re-exported ") + rows.size() + " rows for " + ids.size() + " payments");
    }

    /** APPROVED payments that have a CONFIRMED allocation, locked ascending. The status is checked under the lock. */
    private List<Long> lockApproved() {
        return jdbc.queryForList("SELECT p.id FROM payment p WHERE p.status = 'APPROVED' AND EXISTS (SELECT 1 FROM allocation a"
                + " WHERE a.payment_id = p.id AND a.status = 'CONFIRMED') ORDER BY p.id FOR UPDATE OF p", Long.class);
    }

    private List<Long> lockBatchPayments(long batchId) {
        Integer exists = jdbc.queryForObject("SELECT count(*) FROM export_batch WHERE id = ?", Integer.class, batchId);
        if (exists == null || exists == 0) throw ExportException.notFound("the export batch does not exist");
        List<Long> ids = jdbc.query("SELECT p.id, p.status FROM payment p WHERE p.id IN (SELECT payment_id FROM export_batch_payment"
                + " WHERE batch_id = ?) ORDER BY p.id FOR UPDATE OF p", (ResultSet rs) -> {
                    List<Long> out = new ArrayList<>();
                    while (rs.next()) {
                        if (!"EXPORTED".equals(rs.getString(2))) {
                            throw new ExportException(409, "BATCH_CHANGED", "payment " + rs.getLong(1) + " of the batch is no longer EXPORTED");
                        }
                        out.add(rs.getLong(1));
                    }
                    return out;
                }, batchId);
        return ids;
    }

    private List<ExportRow> loadRows(List<Long> ids) {
        return jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(ROWS_SQL);
            ps.setArray(1, con.createArrayOf("bigint", ids.toArray()));
            ps.setFetchSize(2000);
            return ps;
        }, (rs, i) -> new ExportRow(rs.getLong(1), rs.getObject(2, java.time.LocalDate.class), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10),
                rs.getString(11), "EXPORTED"));
    }

    /**
     * The OUTBOUND_PATH setting as an existing, writable directory. The value must be absolute without '..' (the same
     * rule as when it is saved, checked again here because the row may have been changed by hand). Created if absent.
     */
    private Path outboundDir() {
        String raw = settings.get(SettingKey.OUTBOUND_PATH);
        String err = SettingKey.OUTBOUND_PATH.validate(raw);
        if (err != null) throw ExportException.badRequest("the OUTBOUND_PATH setting is invalid: " + err);
        Path dir;
        try {
            dir = Paths.get(raw).normalize();
            Files.createDirectories(dir);
            if (!Files.isDirectory(dir) || !Files.isWritable(dir)) throw new IOException("not writable");
            return dir.toRealPath();
        } catch (IOException | RuntimeException e) {
            log.warn("outbound folder unusable: {}", e.toString());
            throw new ExportException(500, "OUTBOUND_UNAVAILABLE",
                    "the outbound folder cannot be created or written to. Check the OUTBOUND_PATH setting and its permissions.", e);
        }
    }

    /** Only [a-z0-9-]: the profile name never reaches the file system in raw form. */
    static String slug(String name) {
        String s = java.text.Normalizer.normalize(name == null ? "" : name, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 40) s = s.substring(0, 40).replaceAll("-+$", "");
        return s.isEmpty() ? "export" : s;
    }

    private static String json(Map<String, Object> d) {
        try {
            return JSON.writeValueAsString(d);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteQuietly(Path p) {
        if (p == null) return;
        try {
            Files.deleteIfExists(p);
        } catch (IOException e) {
            log.warn("could not delete {}: {}", p.getFileName(), e.toString());
        }
    }
}
