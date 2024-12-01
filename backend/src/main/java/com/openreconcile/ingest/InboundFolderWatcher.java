package com.openreconcile.ingest;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Imports files dropped into the inbound folder. The folder and the poll interval are read from the
 * settings at the start of every cycle, so an admin can change them while the application runs. The
 * next cycle is scheduled when the current one ends, not at a fixed rate.
 *
 * <p>Files directly in the folder are read without an input profile (NACHA and any plugin that needs
 * none). A file in a subfolder named like an input profile uses that profile. Hidden and temporary
 * files, symlinks and anything that resolves outside the folder are ignored. A file is read only when
 * its size and modification time were the same on the previous poll and it is at least 2 seconds old,
 * so a half copied file is never imported. Finished files move to {@code processed/}, failed ones to
 * {@code failed/} with a {@code <name>.error.txt} beside them.
 */
@Component
public class InboundFolderWatcher {
    private static final Logger log = LoggerFactory.getLogger(InboundFolderWatcher.class);
    static final String PROCESSED = "processed";
    static final String FAILED = "failed";
    private static final long MAX_BYTES = 50L * 1024 * 1024;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS").withZone(ZoneOffset.UTC);

    private record Snapshot(long size, long modified) {}

    private record Candidate(Path path, Long profileId) {}

    private final SettingsService settings;
    private final ImportService imports;
    private final InputProfileService profiles;
    private final boolean enabled;

    private final Map<Path, Snapshot> seen = new HashMap<>();
    private final Map<Path, ImportService.Submission> pending = new LinkedHashMap<>();
    /** Files whose handling failed (usually the move) and the state they were in. Skipped until they change. */
    private final Map<Path, Snapshot> failedMoves = new HashMap<>();
    private final Set<String> loggedUnknownFolders = new HashSet<>();
    private volatile ScheduledExecutorService scheduler;
    private volatile long minAgeMillis = 2000;
    private volatile long waitSeconds = 600;
    private volatile long lastDelay;

    public InboundFolderWatcher(SettingsService settings, ImportService imports, InputProfileService profiles,
                                @Value("${app.inbound.watcher-enabled:true}") boolean enabled) {
        this.settings = settings;
        this.imports = imports;
        this.profiles = profiles;
        this.enabled = enabled;
    }

    // ---- scheduling

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!enabled) {
            log.info("Inbound folder watcher is disabled");
            return;
        }
        schedule(1);
    }

    private synchronized void schedule(long seconds) {
        if (scheduler == null) {
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "inbound-watcher");
                t.setDaemon(true);
                return t;
            });
        }
        lastDelay = seconds;
        try {
            scheduler.schedule(this::runAndReschedule, seconds, TimeUnit.SECONDS);
        } catch (RuntimeException stopped) {
            log.debug("Inbound watcher is stopped, not rescheduling");
        }
    }

    /** One cycle, then the next one after the interval that is set right now. Never throws. */
    void runAndReschedule() {
        try {
            cycle();
        } catch (Throwable t) {
            if (t instanceof Error && !(t instanceof AssertionError)) throw (Error) t;
            log.error("Inbound folder cycle failed: {}", t.toString());
        }
        long delay = 30;
        try {
            delay = settings.getInt(SettingKey.INBOUND_POLL_SECONDS);
        } catch (RuntimeException e) {
            log.error("Could not read INBOUND_POLL_SECONDS, using 30: {}", e.toString());
        }
        schedule(delay);
    }

    @PreDestroy
    void stop() {
        ScheduledExecutorService s = scheduler;
        if (s != null) s.shutdownNow();
    }

    long lastScheduledDelaySeconds() {
        return lastDelay;
    }

    void setMinAgeMillis(long millis) {
        this.minAgeMillis = millis;
    }

    void setWaitSeconds(long seconds) {
        this.waitSeconds = seconds;
    }

    // ---- one cycle

    /** Scans the inbound folder once. Problems with one file are logged and do not affect the others. */
    public synchronized void cycle() {
        Path root = Paths.get(settings.get(SettingKey.INBOUND_PATH));
        try {
            Files.createDirectories(root.resolve(PROCESSED));
            Files.createDirectories(root.resolve(FAILED));
        } catch (IOException e) {
            log.error("Cannot create the inbound folders under {}: {}", root, e.toString());
            return;
        }
        Path realRoot;
        try {
            realRoot = root.toRealPath();
        } catch (IOException e) {
            log.error("Cannot resolve the inbound folder {}: {}", root, e.toString());
            return;
        }
        finishPending(realRoot);
        Set<Path> present = new HashSet<>();
        for (Candidate c : candidates(realRoot)) {
            present.add(c.path());
            try {
                handle(realRoot, c);
            } catch (Exception e) {
                log.error("Inbound file {} could not be handled, it is skipped until it changes: {}",
                        c.path().getFileName(), e.toString());
                rememberFailure(c.path());
            }
        }
        seen.keySet().retainAll(present);
        failedMoves.keySet().retainAll(present);
    }

    private List<Candidate> candidates(Path realRoot) {
        List<Candidate> out = new ArrayList<>();
        Map<String, Long> profileIds = new HashMap<>();
        try {
            for (InputProfile p : profiles.list()) profileIds.put(p.getName().toLowerCase(Locale.ROOT), p.getId());
        } catch (RuntimeException e) {
            log.error("Could not load the input profiles, only profile free files are read: {}", e.toString());
        }
        try (Stream<Path> entries = Files.list(realRoot)) {
            for (Path entry : (Iterable<Path>) entries.sorted()::iterator) {
                String name = entry.getFileName().toString();
                if (ignoredName(name) || Files.isSymbolicLink(entry)) continue;
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (lower.equals(PROCESSED) || lower.equals(FAILED)) continue;
                    Long profileId = profileIds.get(lower);
                    if (profileId == null) {
                        if (loggedUnknownFolders.add(lower)) {
                            log.info("Ignoring inbound folder '{}': no input profile has that name", name);
                        }
                        continue;
                    }
                    addFiles(out, entry, profileId);
                } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    out.add(new Candidate(entry, null));
                }
            }
        } catch (IOException | RuntimeException e) {
            log.error("Could not list the inbound folder {}: {}", realRoot, e.toString());
        }
        return out;
    }

    private void addFiles(List<Candidate> out, Path dir, Long profileId) {
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files.sorted()::iterator) {
                if (ignoredName(f.getFileName().toString()) || Files.isSymbolicLink(f)) continue;
                if (Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) out.add(new Candidate(f, profileId));
            }
        } catch (IOException e) {
            log.error("Could not list the inbound folder {}: {}", dir, e.toString());
        }
    }

    static boolean ignoredName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.startsWith(".") || n.startsWith("~") || n.endsWith(".part") || n.endsWith(".tmp")
                || n.endsWith(".crdownload");
    }

    private void handle(Path realRoot, Candidate c) throws IOException {
        Path file = c.path();
        // Defence in depth: the real location must still be inside the inbound root.
        if (!file.toRealPath().startsWith(realRoot)) {
            log.warn("Ignoring {}: it resolves outside the inbound folder", file);
            return;
        }
        if (pending.containsKey(file)) return;
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        Snapshot now = new Snapshot(attrs.size(), attrs.lastModifiedTime().toMillis());
        Snapshot before = seen.put(file, now);
        Snapshot failed = failedMoves.get(file);
        if (failed != null) {
            if (failed.equals(now)) return;   // handling failed before and nothing changed since
            failedMoves.remove(file);
        }
        boolean oldEnough = System.currentTimeMillis() - now.modified() >= minAgeMillis;
        if (!now.equals(before) || !oldEnough) return;

        String name = file.getFileName().toString();
        if (attrs.size() == 0) {
            reject(realRoot, file, "the file is empty");
            return;
        }
        if (attrs.size() > MAX_BYTES) {
            reject(realRoot, file, "the file is larger than 50 MB");
            return;
        }
        byte[] content;
        try {
            content = Files.readAllBytes(file);
        } catch (IOException e) {
            reject(realRoot, file, "the file could not be read: " + e.getMessage());
            return;
        }
        BasicFileAttributes after = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (after.size() != now.size() || after.lastModifiedTime().toMillis() != now.modified()) {
            seen.put(file, new Snapshot(after.size(), after.lastModifiedTime().toMillis()));
            return;   // changed while we read it: wait for the next stable poll
        }
        ImportService.Submission sub;
        try {
            sub = imports.submitTracked(name, content, Optional.ofNullable(c.profileId()), Optional.empty(),
                    ImportSource.INBOUND, ImportService.SYSTEM_USER);
        } catch (JobRunner.QueueFullException e) {
            log.warn("Import queue is full, {} stays in the inbound folder for the next cycle", name);
            return;
        } catch (IllegalArgumentException e) {
            reject(realRoot, file, e.getMessage());
            return;
        }
        try {
            finish(realRoot, file, sub.done().get(waitSeconds, TimeUnit.SECONDS));
        } catch (TimeoutException e) {
            log.warn("{} is still importing after {} seconds, will move it when it finishes", name, waitSeconds);
            pending.put(file, sub);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pending.put(file, sub);
        } catch (java.util.concurrent.ExecutionException e) {
            reject(realRoot, file, "the import crashed: " + e.getCause());
        }
    }

    private void rememberFailure(Path file) {
        Snapshot s = seen.get(file);
        if (s != null) failedMoves.put(file, s);
    }

    private void finishPending(Path realRoot) {
        for (var it = pending.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (!e.getValue().done().isDone()) continue;
            it.remove();
            try {
                finish(realRoot, e.getKey(), e.getValue().done().get());
            } catch (Exception ex) {
                log.error("Could not finish inbound file {}, it is skipped until it changes: {}",
                        e.getKey().getFileName(), ex.toString());
                rememberFailure(e.getKey());
            }
        }
    }

    private void finish(Path realRoot, Path file, ImportFile result) throws IOException {
        if (ImportFile.FAILED.equals(result.getStatus())) {
            moveToFailed(realRoot, file, result.getMessage() == null ? "import failed" : result.getMessage());
        } else {
            move(realRoot, file, PROCESSED);
        }
    }

    private void reject(Path realRoot, Path file, String reason) throws IOException {
        log.warn("Inbound file {} rejected: {}", file.getFileName(), reason);
        moveToFailed(realRoot, file, reason);
    }

    private void moveToFailed(Path realRoot, Path file, String message) throws IOException {
        Path target = move(realRoot, file, FAILED);
        Files.writeString(target.resolveSibling(target.getFileName() + ".error.txt"), message + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
    }

    /** Moves into processed/ or failed/, with a timestamp prefix when the name is already taken. */
    private Path move(Path realRoot, Path file, String folder) throws IOException {
        Path dir = realRoot.resolve(folder);
        if (!dir.toRealPath().startsWith(realRoot)) throw new IOException(folder + " folder resolves outside the inbound folder");
        String name = file.getFileName().toString();
        Path target = dir.resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || Files.exists(dir.resolve(name + ".error.txt"))) {
            target = dir.resolve(STAMP.format(Instant.now()) + "-" + name);
        }
        try {
            Files.move(file, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(file, target);
        }
        return target;
    }
}
