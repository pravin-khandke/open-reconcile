package com.openreconcile.ingest;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.ingest.plugin.ParserRegistry;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseException;
import com.openreconcile.plugin.api.ParseResult;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs one queued import: reads the stored bytes, lets {@link ParserRegistry} pick a plugin, parses, and
 * saves every record in one transaction. Any problem marks the file FAILED and saves nothing.
 */
@Service
public class ImportProcessor {
    private static final Logger log = LoggerFactory.getLogger(ImportProcessor.class);
    static final String NO_PLUGIN = "no plugin supports this file";
    static final int MAX_MESSAGE = 2000;
    private static final int SAMPLE_BYTES = 4096;

    private final ImportFileRepository files;
    private final UploadStore store;
    private final ParserRegistry registry;
    private final ImportPersister persister;
    private final SettingsService settings;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    public ImportProcessor(ImportFileRepository files, UploadStore store, ParserRegistry registry,
                           ImportPersister persister, SettingsService settings, TransactionTemplate tx,
                           ApplicationEventPublisher events) {
        this.files = files;
        this.store = store;
        this.registry = registry;
        this.persister = persister;
        this.settings = settings;
        this.tx = tx;
        this.events = events;
    }

    /** Never throws for a bad file: the result row carries the status. */
    public ImportFile process(long id) {
        ImportFile f = tx.execute(s -> {
            ImportFile row = files.findById(id).orElse(null);
            if (row == null || !ImportFile.QUEUED.equals(row.getStatus())) return row;
            row.setStatus(ImportFile.RUNNING);
            return files.save(row);
        });
        if (f == null) throw new IllegalStateException("import " + id + " does not exist");
        if (!ImportFile.RUNNING.equals(f.getStatus())) return f;   // not ours to run (already handled)

        String pluginId = null;
        try {
            if (f.getStoredPath() == null) return fail(id, null, "the stored upload is no longer available");
            byte[] content = store.read(f.getStoredPath());
            byte[] head = Arrays.copyOf(content, Math.min(content.length, SAMPLE_BYTES));
            Optional<FileTypePlugin> picked = registry.pick(new FileSample(f.getName(), head));
            if (picked.isEmpty()) return fail(id, null, NO_PLUGIN);
            FileTypePlugin plugin = picked.get();
            pluginId = plugin.id();

            String currency = f.getCurrency() != null ? f.getCurrency() : settings.get(SettingKey.DEFAULT_CURRENCY);
            Map<String, String> options = new HashMap<>();
            options.put("currency", currency);
            if (f.getInputProfileId() != null) options.put("inputProfileId", String.valueOf(f.getInputProfileId()));
            ParseResult result = plugin.parse(new ByteArrayInputStream(content), new ParseContext(options));

            final String kind = pluginId;
            ImportFile done = tx.execute(s -> {
                ImportPersister.Outcome out = persister.persist(id, result, currency);
                ImportFile row = files.findById(id).orElseThrow();
                row.setKind(kind);
                row.setStatus(ImportFile.DONE);
                row.setRowsImported(out.imported());
                row.setRowsSkipped(out.skipped());
                row.setMessage(summary(kind, out));
                row.setFinishedAt(Instant.now());
                return files.save(row);
            });
            // The transaction above has committed: the payments are visible to whoever listens.
            publishCompleted(id);
            return done;
        } catch (ParseException e) {
            String where = e.getRow() > 0 ? "row " + e.getRow() + ": " : "";
            return fail(id, pluginId, where + e.getMessage());
        } catch (ImportValidationException e) {
            return fail(id, pluginId, e.getMessage());
        } catch (Exception e) {
            log.error("Import {} failed unexpectedly", id, e);
            return fail(id, pluginId, "unexpected error: " + e);
        }
    }

    private void publishCompleted(long id) {
        try {
            events.publishEvent(new ImportCompleted(id));
        } catch (RuntimeException e) {
            log.error("Listener for the completed import {} failed: {}", id, e.toString());
        }
    }

    private static String summary(String plugin, ImportPersister.Outcome out) {
        StringBuilder sb = new StringBuilder("[").append(plugin).append("] imported ").append(out.imported())
                .append(", skipped ").append(out.skipped());
        for (String w : out.warnings()) sb.append("\n").append(w);
        return cap(sb.toString());
    }

    static String cap(String s) {
        return s.length() <= MAX_MESSAGE ? s : s.substring(0, MAX_MESSAGE - 3) + "...";
    }

    private ImportFile fail(long id, String pluginId, String reason) {
        String message = cap(pluginId == null || reason.equals(NO_PLUGIN) ? reason : "[" + pluginId + "] " + reason);
        return tx.execute(s -> {
            ImportFile row = files.findById(id).orElseThrow();
            if (pluginId != null) row.setKind(pluginId);
            row.setStatus(ImportFile.FAILED);
            row.setMessage(message);
            row.setFinishedAt(Instant.now());
            return files.save(row);
        });
    }
}
