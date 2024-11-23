package com.openreconcile.ingest;

import com.openreconcile.admin.AuditService;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.profile.InputProfileService;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Accepts a file: computes its SHA-256, records the attempt, keeps the bytes and queues a job. Returns
 * at once, the job runs in the background. A file whose hash is already held by a QUEUED, RUNNING or DONE
 * import is recorded as DUPLICATE and no job is queued. A FAILED import can be submitted again.
 */
@Service
public class ImportService {
    private static final List<String> LIVE = List.of(ImportFile.QUEUED, ImportFile.RUNNING, ImportFile.DONE);
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    static final String SYSTEM_USER = "system";

    /** The saved row and a handle that completes when the job has finished. */
    public record Submission(ImportFile file, CompletableFuture<ImportFile> done) {}

    private final ImportFileRepository files;
    private final UploadStore store;
    private final JobRunner runner;
    private final AuditService audit;
    private final InputProfileService profiles;

    public ImportService(ImportFileRepository files, UploadStore store, JobRunner runner, AuditService audit,
                         InputProfileService profiles) {
        this.files = files;
        this.store = store;
        this.runner = runner;
        this.audit = audit;
        this.profiles = profiles;
    }

    public ImportFile submit(String filename, byte[] content, Optional<Long> inputProfileId, ImportSource source) {
        return submitTracked(filename, content, inputProfileId, Optional.empty(), source, SYSTEM_USER).file();
    }

    public ImportFile submit(String filename, byte[] content, Optional<Long> inputProfileId,
                             Optional<String> currency, ImportSource source, String userName) {
        return submitTracked(filename, content, inputProfileId, currency, source, userName).file();
    }

    /**
     * @throws IllegalArgumentException for an empty file, an unknown input profile or a bad currency code
     * @throws JobRunner.QueueFullException when too many imports are waiting (the row is marked FAILED)
     */
    public Submission submitTracked(String filename, byte[] content, Optional<Long> inputProfileId,
                                    Optional<String> currency, ImportSource source, String userName) {
        if (content == null || content.length == 0) throw new IllegalArgumentException("the file is empty");
        String cur = currency.map(String::trim).filter(c -> !c.isEmpty()).orElse(null);
        if (cur != null && !CURRENCY.matcher(cur).matches()) {
            throw new IllegalArgumentException("currency must be a 3 letter uppercase code");
        }
        if (inputProfileId.isPresent() && profiles.findById(inputProfileId.get()).isEmpty()) {
            throw new IllegalArgumentException("unknown input profile " + inputProfileId.get());
        }
        String name = ImportFileNames.sanitize(filename);
        String sha = sha256(content);
        String user = userName == null || userName.isBlank() ? SYSTEM_USER : userName;

        ImportFile row = new ImportFile(name, sha, "UNKNOWN", ImportFile.QUEUED);
        row.setSource(source.name());
        row.setInputProfileId(inputProfileId.orElse(null));
        row.setCurrency(cur);

        Optional<ImportFile> holder = files.findFirstBySha256AndStatusIn(sha, LIVE);
        if (holder.isEmpty()) {
            try {
                row = files.saveAndFlush(row);
            } catch (DataIntegrityViolationException race) {
                // Another submit of the same bytes won between the check and the insert.
                holder = files.findFirstBySha256AndStatusIn(sha, LIVE);
                if (holder.isEmpty()) throw race;
            }
        }
        if (holder.isPresent()) {
            ImportFile h = holder.get();
            ImportFile dup = new ImportFile(name, sha, h.getKind(), ImportFile.DUPLICATE);
            dup.setSource(source.name());
            dup.setInputProfileId(inputProfileId.orElse(null));
            dup.setDuplicateOf(h.getId());
            dup.setMessage("same content as import " + h.getId() + " (" + h.getName() + ")");
            dup.setFinishedAt(Instant.now());
            dup = files.save(dup);
            auditSubmitted(user, dup);
            return new Submission(dup, CompletableFuture.completedFuture(dup));
        }

        try {
            row.setStoredPath(store.save(row.getId(), sha, content).toString());
            row = files.save(row);
        } catch (IOException e) {
            markFailed(row, "could not store the upload: " + e.getMessage());
            throw new IllegalStateException("could not store the upload", e);
        }
        auditSubmitted(user, row);
        try {
            CompletableFuture<ImportFile> done = runner.enqueue(row.getId());
            return new Submission(row, done);
        } catch (JobRunner.QueueFullException e) {
            markFailed(row, e.getMessage());
            throw e;
        }
    }

    private void markFailed(ImportFile row, String message) {
        row.setStatus(ImportFile.FAILED);
        row.setMessage(ImportProcessor.cap(message));
        row.setFinishedAt(Instant.now());
        files.save(row);
    }

    private void auditSubmitted(String user, ImportFile f) {
        audit.record(user, "IMPORT_SUBMITTED", "import_file", String.valueOf(f.getId()),
                "name=" + f.getName() + " sha256=" + f.getSha256() + " source=" + f.getSource() + " status=" + f.getStatus());
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
