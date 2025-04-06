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
import java.nio.file.Files;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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
import java.util.concurrent.atomic.AtomicBoolean;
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
 * <p><b>Publish after commit.</b> The file becomes visible to the ERP only after the database commit, so a file the
 * ERP read always belongs to a committed batch. Steps: (1) in one transaction the payment rows are locked
 * {@code ORDER BY id FOR UPDATE} and the APPROVED check is part of the same statement, so it is verified under the
 * lock: a concurrent export waits, then no longer sees those payments and returns an empty result. (2) The batch row is
 * inserted ({@code published=false}, with the temp file name), the file is written to a hidden {@code .export-N.tmp}
 * in the outbound folder, fsynced and given the OUTBOUND_FILE_MODE permissions. (3) The payments are set to EXPORTED
 * (version + 1, exported_at, exported_by) and the batch payments and the audit entry are written. (4) Commit.
 * (5) After the commit the temp file is renamed atomically to its final name, the folder is fsynced and the batch is
 * marked {@code published=true}. Export never changes invoices, so the lock order of the review (payments
 * ascending, then invoices ascending) still holds.
 *
 * <p><b>Failure.</b> If the transaction rolls back the temp file is deleted and nothing else exists. A final file is
 * never deleted by the export: after the commit its outcome is certain, or the temp file is kept when it is not
 * (a commit error is checked against the batch table first). If the rename after the commit fails, the payments stay
 * EXPORTED, the batch stays {@code published=false}, the temp file stays and the caller gets a 500
 * PUBLISH_FAILED that names the batch. {@link #reconcile} (run at startup and callable) publishes such batches and
 * deletes orphan temp files (no unpublished batch refers to them, older than the given age). The ERP pickup must
 * ignore names starting with a dot. A JVM crash between the commit and the rename is repaired by the startup run.
 *
 * <p><b>Re-export</b> of a published batch writes its rows again to a new file as a new batch with the given profile (the
 * batch's own when none is given). Statuses and versions do not change (EXPORTED payments cannot be reopened, so the
 * CONFIRMED allocations are the same). The audit entry carries {@code reExport=true} and the original batch id.
 * Re-export of an unpublished batch finishes that batch in place (see {@link #reExport(Long, Long, boolean, String)}).
 */
@Service
public class ExportService {
    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern TEMP_NAME = Pattern.compile("\\.export-\\d+\\.tmp");
    private static final Duration STARTUP_MIN_AGE = Duration.ofMinutes(5);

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

    /** Test seams: run as the last step inside the transaction (before the commit) and right before the rename. */
    private volatile Consumer<Path> beforeCommitHook;
    private volatile Consumer<Path> beforePublishHook;
    private volatile Runnable afterCommitHook;

    public ExportService(JdbcTemplate jdbc, PlatformTransactionManager tm, SettingsService settings,
                         OutputProfileService profiles, AuditService audit) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.settings = settings;
        this.profiles = profiles;
        this.audit = audit;
    }

    void setBeforeCommitHook(Consumer<Path> hook) { this.beforeCommitHook = hook; }

    void setBeforePublishHook(Consumer<Path> hook) { this.beforePublishHook = hook; }

    void setAfterCommitHook(Runnable hook) { this.afterCommitHook = hook; }

    /** Exports every APPROVED payment with the given profile. {@code actor} is the user name for the audit. */
    public ExportResult export(Long outputProfileId, String actor) {
        return run(outputProfileId, null, actor);
    }

    /** Same as {@link #reExport(Long, Long, boolean, String)} without force. */
    public ExportResult reExport(Long outputProfileId, Long batchId, String actor) {
        return reExport(outputProfileId, batchId, false, actor);
    }

    /**
     * Re-export of a batch. 404 when the batch does not exist.
     *
     * <p>A <b>published</b> batch is written again to a new file as a new batch (re_export=true, source batch set), with
     * the given profile or the batch's own. An <b>unpublished</b> batch (committed, file never delivered under its final
     * name) is finished in place and never gets a second batch or a second file: its own temp file is published, or, if
     * the final file is already there, only the flag is set. When both files are missing nobody can tell whether the file
     * was never published or was published and taken by the ERP, so this needs {@code force=true} (409 otherwise); then
     * the file is regenerated into the same batch with the same final name. That case needs the batch's own profile
     * (a different {@code outputProfileId} is a 409) and a profile whose format still matches the file extension.
     */
    public ExportResult reExport(Long outputProfileId, Long batchId, boolean force, String actor) {
        if (batchId == null) throw ExportException.badRequest("batch id is required");
        List<Map<String, Object>> found = jdbc.queryForList("SELECT profile_id, published FROM export_batch WHERE id = ?", batchId);
        if (found.isEmpty()) throw ExportException.notFound("the export batch does not exist");
        if (!(Boolean) found.get(0).get("published")) return recover(outputProfileId, batchId, force, actor);
        Long profileId = outputProfileId != null ? outputProfileId : ((Number) found.get(0).get("profile_id")).longValue();
        return run(profileId, batchId, actor);
    }

    /** Finishes a committed but unpublished batch in place, see {@link #reExport(Long, Long, boolean, String)}. */
    private ExportResult recover(Long requestedProfile, long batchId, boolean force, String actor) {
        Path dir = outboundDir();
        Map<String, Object> b = jdbc.queryForMap("SELECT profile_id, file_name, temp_file_name, row_count, payment_count FROM export_batch WHERE id = ?", batchId);
        long batchProfile = ((Number) b.get("profile_id")).longValue();
        int rowCount = ((Number) b.get("row_count")).intValue();
        int paymentCount = ((Number) b.get("payment_count")).intValue();
        String finalName = (String) b.get("file_name");
        String tempName = (String) b.get("temp_file_name");
        if (requestedProfile != null && requestedProfile != batchProfile) {
            throw new ExportException(409, "PROFILE_MISMATCH", "batch " + batchId + " was written with another output profile: an unpublished batch is finished with its own profile");
        }
        boolean tempThere = tempName != null && Files.exists(dir.resolve(tempName));
        if (!tempThere && !Files.exists(dir.resolve(finalName))) {
            if (!force) {
                throw new ExportException(409, "FILE_MAYBE_DELIVERED", "the file of batch " + batchId + " is missing from the outbound folder and it may already"
                        + " have been delivered (picked up by the ERP). Check the ERP before forcing a regeneration (force=true).");
            }
            OutputProfile profile = profiles.findById(batchProfile).orElse(null);
            if (profile == null) throw ExportException.notFound("the output profile of the batch does not exist");
            try {
                profiles.validate(profile);
            } catch (IllegalArgumentException e) {
                throw ExportException.badRequest(e.getMessage());
            }
            String ext = profile.getFormat().name().toLowerCase(Locale.ROOT);
            if (!finalName.endsWith("." + ext)) {
                throw new ExportException(409, "FORMAT_CHANGED", "the output profile format is now " + profile.getFormat() + " but the file of batch "
                        + batchId + " is " + finalName.substring(finalName.lastIndexOf('.') + 1) + ": it cannot be regenerated under that name");
            }
            AtomicReference<Path> tmp = new AtomicReference<>();
            String chosen;
            try {
                chosen = tx.execute(st -> {
                    // the batch row is the mutex of concurrent recoveries
                    Map<String, Object> cur = jdbc.queryForMap("SELECT published, temp_file_name FROM export_batch WHERE id = ? FOR UPDATE", batchId);
                    if ((Boolean) cur.get("published")) return null;
                    String curTemp = (String) cur.get("temp_file_name");
                    if (curTemp != null && Files.exists(dir.resolve(curTemp))) return curTemp;
                    List<Long> ids = lockBatchPayments(batchId);
                    Path t = writeTemp(profile, loadRows(ids), dir, tmp);
                    jdbc.update("UPDATE export_batch SET temp_file_name = ? WHERE id = ?", t.getFileName().toString(), batchId);
                    return t.getFileName().toString();
                });
            } catch (RuntimeException e) {
                deleteQuietly(tmp.get());
                if (e instanceof ExportException ee) throw ee;
                throw ExportException.failed("the export file could not be written again", e);
            }
            if (chosen == null) return new ExportResult(dir.resolve(finalName), batchId, rowCount, paymentCount, "batch " + batchId + " is already published");
            tempName = chosen;
        }
        publish(dir, batchId, tempName, finalName);
        try {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("batchId", batchId);
            d.put("file", finalName);
            d.put("rows", rowCount);
            d.put("payments", paymentCount);
            d.put("reExport", true);
            d.put("originalBatchId", batchId);
            d.put("recoveredUnpublishedBatch", true);
            audit.record(actor, "EXPORT", "export_batch", String.valueOf(batchId), json(d));
        } catch (RuntimeException e) {
            log.error("batch {} was published but its audit entry could not be written", batchId, e);
        }
        return new ExportResult(dir.resolve(finalName), batchId, rowCount, paymentCount, "published the file of batch " + batchId);
    }

    private record Pending(long batchId, String tempName, String finalName, int rows, int payments, String message) {}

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
        AtomicBoolean bodyDone = new AtomicBoolean();
        Pending pending;
        try {
            pending = tx.execute(st -> {
                Pending p = inTransaction(profile, reExportOf, actor, dir, tmp);
                bodyDone.set(true);
                return p;
            });
            Runnable h = afterCommitHook;
            if (h != null) h.run();
        } catch (RuntimeException e) {
            // An error before the commit statement rolled everything back: the temp file can go. An error in or after the
            // commit phase may hide a successful commit: finish the batch if it exists, else keep the temp file for the sweep.
            boolean unknown = false;
            try {
                pending = bodyDone.get() ? committedBatch(tmp.get()) : null;
            } catch (OutcomeUnknown u) {
                pending = null;
                unknown = true;
            }
            if (pending == null) {
                if (!bodyDone.get()) deleteQuietly(tmp.get());
                if (unknown) {
                    log.error("export outcome unknown", e);
                    throw ExportException.failed("the outcome of the export is unknown: the database could not be asked whether it was committed."
                            + " Check the batch list before running the export again.", e);
                }
                if (e instanceof ExportException ee) throw ee;
                log.error("export failed", e);
                throw ExportException.failed(bodyDone.get()
                        ? "the export failed while committing and was rolled back: nothing was published and no batch was recorded. Run the export again."
                        : "the export failed and was rolled back: no payment was marked exported and no file was left", e);
            }
            log.warn("commit reported an error but batch {} exists, publishing it", pending.batchId());
        }
        if (pending == null) return ExportResult.empty("there are no approved payments to export");
        Path target = dir.resolve(pending.finalName());
        publish(dir, pending.batchId(), pending.tempName(), pending.finalName());
        return new ExportResult(target, pending.batchId(), pending.rows(), pending.payments(), pending.message());
    }

    private Pending inTransaction(OutputProfile profile, Long reExportOf, String actor, Path dir, AtomicReference<Path> tmpRef) {
        List<Long> ids = reExportOf == null ? lockApproved() : lockBatchPayments(reExportOf);
        if (ids.isEmpty()) return null;
        List<ExportRow> rows = loadRows(ids);
        if (rows.isEmpty()) return null;

        long batchId = jdbc.queryForObject("INSERT INTO export_batch(profile_id, file_name, row_count, payment_count, created_by, re_export,"
                + " source_batch_id, published) VALUES (?, '', ?, ?, ?, ?, ?, FALSE) RETURNING id", Long.class,
                profile.getId(), rows.size(), ids.size(), actor, reExportOf != null, reExportOf);
        String finalName = slug(profile.getName()) + "_" + LocalDateTime.now(ZoneOffset.UTC).format(STAMP) + "_" + batchId
                + "." + profile.getFormat().name().toLowerCase(Locale.ROOT);
        if (!dir.resolve(finalName).getParent().equals(dir)) throw ExportException.failed("the file name is not valid", null);
        Path written = writeTemp(profile, rows, dir, tmpRef);
        jdbc.update("UPDATE export_batch SET file_name = ?, temp_file_name = ? WHERE id = ?", finalName, written.getFileName().toString(), batchId);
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
        d.put("file", finalName);
        d.put("rows", rows.size());
        d.put("payments", ids.size());
        d.put("reExport", reExportOf != null);
        d.put("originalBatchId", reExportOf);
        audit.record(actor, "EXPORT", "export_batch", String.valueOf(batchId), json(d));
        Consumer<Path> hook = beforeCommitHook;
        if (hook != null) hook.accept(dir);
        return new Pending(batchId, tmpRef.get().getFileName().toString(), finalName, rows.size(), ids.size(),
                (reExportOf == null ? "exported " : "re-exported ") + rows.size() + " rows for " + ids.size() + " payments");
    }

    /** Writes the rows to a new hidden temp file in the outbound folder: mode applied, fsynced. */
    private Path writeTemp(OutputProfile profile, List<ExportRow> rows, Path dir, AtomicReference<Path> tmpRef) {
        try {
            Path tmp = Files.createTempFile(dir, ".export-", ".tmp");
            tmpRef.set(tmp);
            applyMode(tmp);
            try (FileOutputStream fos = new FileOutputStream(tmp.toFile())) {
                if (profile.getFormat() == ProfileFormat.CSV) CsvWriter.write(profile, rows, fos);
                else XlsWriter.write(profile, rows, fos);
                fos.flush();
                fos.getFD().sync();
            }
            return tmp;
        } catch (IOException e) {
            throw ExportException.failed("the export file could not be written to the outbound folder", e);
        }
    }

    /**
     * Makes the committed batch's file visible without ever overwriting a file: a hard link from the temp name to the
     * final name fails if the final name exists, then the temp name is removed. (Without hard links the check and the
     * atomic rename are used.) Then the folder is fsynced and the batch flagged published. If the file is in place but the flag
     * cannot be written (after retries) the error says so, so that nobody re-exports a file that is already there.
     */
    private void publish(Path dir, long batchId, String tempName, String finalName) {
        Path target = dir.resolve(finalName);
        try {
            Consumer<Path> hook = beforePublishHook;
            if (hook != null) hook.accept(target);
            Path tmp = tempName == null ? null : dir.resolve(tempName);
            if (tmp == null || !Files.exists(tmp)) {
                // the rename already happened (a crash before the flag was set): only the flag is missing
                if (!Files.exists(target)) throw new IOException("neither the temp file nor the final file exists");
            } else {
                linkThenRemove(tmp, target);
                syncDirectory(dir);
            }
        } catch (IOException | RuntimeException e) {
            log.error("batch {} is committed but its file could not be published", batchId, e);
            throw new ExportException(500, "PUBLISH_FAILED", "the export was saved as batch " + batchId + " and its payments are EXPORTED,"
                    + " but the file could not be put in the outbound folder. Fix the folder and re-export batch " + batchId
                    + ". The file is also published again automatically when the application starts.", e);
        }
        RuntimeException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                jdbc.update("UPDATE export_batch SET published = TRUE, temp_file_name = NULL WHERE id = ?", batchId);
                return;
            } catch (RuntimeException e) {
                last = e;
                try {
                    Thread.sleep(100L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.error("batch {}: the file is in the outbound folder but the published flag could not be set", batchId, last);
        throw new ExportException(500, "PUBLISHED_FLAG_PENDING", "the file of batch " + batchId + " IS in the outbound folder, but the batch could not be"
                + " marked as published. Do not re-export it. The batch is marked published at the next start of the application.", last);
    }

    private static volatile boolean linkWarned;

    private static void linkThenRemove(Path tmp, Path target) throws IOException {
        try {
            Files.createLink(target, tmp);
        } catch (FileAlreadyExistsException e) {
            if (!Files.exists(tmp)) return;
            if (sameFile(tmp, target)) {
                // a concurrent publisher already linked this very file: only its temp name is left
                Files.deleteIfExists(tmp);
                return;
            }
            if (!Files.exists(tmp)) return; // the concurrent publisher removed its temp name meanwhile
            throw new IOException("the final file already exists and is never overwritten");
        } catch (NoSuchFileException e) {
            if (Files.exists(target)) return;
            throw e;
        } catch (UnsupportedOperationException | SecurityException | FileSystemException e) {
            if (!linkWarned) {
                linkWarned = true;
                log.warn("hard links are not available in the outbound folder, using check and atomic rename: {}", e.toString());
            }
            if (Files.exists(target)) throw new IOException("the final file already exists and is never overwritten");
            moveAtomically(tmp, target);
            return;
        }
        try {
            Files.deleteIfExists(tmp);
        } catch (IOException e) {
            log.warn("could not remove temp file {} after publishing: {}", tmp.getFileName(), e.toString());
        }
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    private static void moveAtomically(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (NoSuchFileException e) {
            // another publisher (the startup reconciler) was faster: fine when the final file is there
            if (!Files.exists(to)) throw e;
        }
    }

    private static void syncDirectory(Path dir) {
        try (FileChannel ch = FileChannel.open(dir, StandardOpenOption.READ)) {
            ch.force(true);
        } catch (IOException | RuntimeException e) {
            log.debug("directory fsync is not supported here: {}", e.toString());
        }
    }

    /** The batch that owns this temp file, or null when there is none or the question cannot be answered. */
    private Pending committedBatch(Path tmp) {
        if (tmp == null) return null;
        try {
            List<Pending> l = jdbc.query("SELECT id, file_name, row_count, payment_count FROM export_batch WHERE temp_file_name = ?",
                    (rs, i) -> new Pending(rs.getLong(1), tmp.getFileName().toString(), rs.getString(2), rs.getInt(3), rs.getInt(4),
                            "exported " + rs.getInt(3) + " rows for " + rs.getInt(4) + " payments"), tmp.getFileName().toString());
            return l.isEmpty() ? null : l.get(0);
        } catch (RuntimeException e) {
            log.warn("could not tell if the export was committed, the temp file is kept for the sweep: {}", e.toString());
            throw new OutcomeUnknown();
        }
    }

    private static final class OutcomeUnknown extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** Applies OUTBOUND_FILE_MODE where the file system has POSIX permissions. */
    private void applyMode(Path file) {
        try {
            int mode = Integer.parseInt(settings.get(SettingKey.OUTBOUND_FILE_MODE), 8);
            Set<PosixFilePermission> perms = EnumSet.noneOf(PosixFilePermission.class);
            PosixFilePermission[] order = {PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
                PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
                PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE};
            for (int i = 0; i < 9; i++) if ((mode & (1 << (8 - i))) != 0) perms.add(order[i]);
            Files.setPosixFilePermissions(file, perms);
        } catch (UnsupportedOperationException e) {
            log.warn("OUTBOUND_FILE_MODE is not applied: this file system has no POSIX permissions");
        } catch (IOException | RuntimeException e) {
            log.warn("OUTBOUND_FILE_MODE could not be applied: {}", e.toString());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void reconcileAtStartup() {
        try {
            reconcile(STARTUP_MIN_AGE);
        } catch (RuntimeException e) {
            log.warn("export reconciliation at startup failed: {}", e.toString());
        }
    }

    /**
     * Repairs after a crash or a failed rename: committed batches that are not published yet get their temp file
     * renamed to the final name (and are marked published), and temp files that no unpublished batch refers to and
     * that are older than {@code minAge} are deleted. Never deletes a referenced temp file or a final file.
     *
     * @return the number of batches published
     */
    public int reconcile(Duration minAge) {
        Path dir;
        try {
            String raw = settings.get(SettingKey.OUTBOUND_PATH);
            if (SettingKey.OUTBOUND_PATH.validate(raw) != null) return 0;
            dir = Paths.get(raw).normalize();
            if (!Files.isDirectory(dir)) return 0;
            dir = dir.toRealPath();
        } catch (IOException | RuntimeException e) {
            return 0;
        }
        int published = 0;
        Set<String> referenced = new HashSet<>();
        for (Map<String, Object> b : jdbc.queryForList("SELECT id, file_name, temp_file_name FROM export_batch WHERE NOT published")) {
            long id = ((Number) b.get("id")).longValue();
            String tempName = (String) b.get("temp_file_name");
            String finalName = (String) b.get("file_name");
            if (tempName != null) referenced.add(tempName);
            try {
                boolean tmpThere = tempName != null && Files.exists(dir.resolve(tempName));
                if (tmpThere && Files.exists(dir.resolve(finalName))) {
                    log.warn("batch {} has a temp file and a final file: the final file is never overwritten", id);
                    continue;
                }
                if (tmpThere) {
                    linkThenRemove(dir.resolve(tempName), dir.resolve(finalName));
                    syncDirectory(dir);
                } else if (!Files.exists(dir.resolve(finalName))) {
                    log.warn("batch {} is not published and its file is missing. It may already have been delivered: check the ERP before regenerating it (re-export with force)", id);
                    continue;
                }
                jdbc.update("UPDATE export_batch SET published = TRUE, temp_file_name = NULL WHERE id = ?", id);
                published++;
            } catch (IOException | RuntimeException e) {
                log.warn("batch {} could not be published yet: {}", id, e.toString());
            }
        }
        try (var s = Files.list(dir)) {
            for (Path f : s.toList()) {
                String name = f.getFileName().toString();
                if (!TEMP_NAME.matcher(name).matches() || referenced.contains(name) || !Files.isRegularFile(f)) continue;
                if (Instant.now().minus(minAge).isBefore(Files.getLastModifiedTime(f).toInstant())) continue;
                // ask again right before the delete: a batch may have been committed meanwhile
                Integer n = jdbc.queryForObject("SELECT count(*) FROM export_batch WHERE temp_file_name = ?", Integer.class, name);
                if (n == null || n > 0) continue;
                deleteQuietly(f);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("could not clean the outbound folder: {}", e.toString());
        }
        return published;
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
