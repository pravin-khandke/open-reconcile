package com.openreconcile.ingest.plugin;

import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Holds the built-in plugins (Spring beans) and the jar plugins found by {@link PluginLoader}, and
 * picks the right plugin for a file. The enabled flag of each plugin is stored in the plugin_state table.
 */
@Component
public class ParserRegistry {
    private static final Logger log = LoggerFactory.getLogger(ParserRegistry.class);

    private record Entry(GuardedPlugin plugin, String id, String name, String version, List<String> fileTypes,
                         boolean builtin) {}

    private record Failed(String id, String name, String error) {}

    private record Snapshot(List<Entry> entries, List<Failed> failed) {}

    private final PluginLoader loader;
    private final List<FileTypePlugin> builtins;
    private final PluginStateRepository stateRepo;
    private final Map<String, Boolean> enabled = new HashMap<>();
    private volatile long supportsTimeoutMillis = 3000;
    private volatile Snapshot snapshot = new Snapshot(List.of(), List.of());

    public ParserRegistry(PluginLoader loader, List<FileTypePlugin> builtins, PluginStateRepository stateRepo) {
        this.loader = loader;
        this.builtins = List.copyOf(builtins);
        this.stateRepo = stateRepo;
    }

    /** How long a plugin may take to answer supports() before it is skipped. Tests shorten it. */
    void setSupportsTimeoutMillis(long millis) {
        this.supportsTimeoutMillis = millis;
    }

    /** Loads the plugins at startup. A problem here is logged and never stops the application. */
    @PostConstruct
    void init() {
        try {
            reload();
        } catch (Throwable t) {
            if (GuardedPlugin.isFatal(t)) throw (Error) t;
            log.error("Plugin loading failed, continuing with the built-in plugins only: {}", t.toString());
            snapshot = new Snapshot(builtinEntries(), List.of());
        }
    }

    private static List<String> safeTypes(FileTypePlugin p) {
        try {
            List<String> t = p.fileTypes();
            return t == null ? List.of() : List.copyOf(t);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private List<Entry> builtinEntries() {
        List<Entry> out = new ArrayList<>();
        for (FileTypePlugin b : builtins) {
            List<String> types = safeTypes(b);
            out.add(new Entry(new GuardedPlugin(b, b.id(), b.name(), b.version(), types, null,
                    () -> supportsTimeoutMillis), b.id(), b.name(), b.version(), types, true));
        }
        return out;
    }

    /** Re-reads the plugin folder and the stored enabled flags. */
    public synchronized void reload() {
        List<Entry> entries = builtinEntries();
        Set<String> reserved = new HashSet<>();
        for (Entry e : entries) reserved.add(e.id());
        List<Failed> failed = new ArrayList<>();
        for (PluginLoader.LoadedJar jar : loader.reload(reserved)) {
            if (jar.error() != null) {
                failed.add(new Failed(jar.failedId(), jar.fileName(), jar.error()));
            } else {
                for (PluginLoader.LoadedPlugin p : jar.plugins()) {
                    entries.add(new Entry(new GuardedPlugin(p.plugin(), p.id(), p.name(), p.version(), p.fileTypes(),
                            jar, () -> supportsTimeoutMillis), p.id(), p.name(), p.version(), p.fileTypes(), false));
                }
            }
        }
        // Jar plugins are asked first so a bank specific plugin beats the generic built-ins.
        entries.sort(Comparator.comparing(Entry::builtin).thenComparing(Entry::id));
        Map<String, Boolean> stored = new HashMap<>();
        stateRepo.findAll().forEach(s -> stored.put(s.getPluginId(), s.isEnabled()));
        synchronized (enabled) {
            enabled.clear();
            enabled.putAll(stored);
        }
        snapshot = new Snapshot(List.copyOf(entries), List.copyOf(failed));
    }

    private boolean isEnabled(String id) {
        synchronized (enabled) {
            return enabled.getOrDefault(id, true);
        }
    }

    /**
     * First enabled plugin whose supports() returns true: jar plugins by id, then built-ins by id. The
     * result is a guarded wrapper, so a failing plugin surfaces as a ParseException that names it.
     */
    public Optional<FileTypePlugin> pick(FileSample sample) {
        for (Entry e : snapshot.entries()) {
            if (!isEnabled(e.id())) continue;
            if (e.plugin().supports(sample)) return Optional.of(e.plugin());
        }
        return Optional.empty();
    }

    public List<PluginInfo> list() {
        Snapshot s = snapshot;
        List<PluginInfo> out = new ArrayList<>();
        for (Entry e : s.entries()) {
            out.add(new PluginInfo(e.id(), e.name(), e.version(), e.fileTypes(), e.builtin(), isEnabled(e.id()), null));
        }
        for (Failed f : s.failed()) out.add(new PluginInfo(f.id(), f.name(), null, List.of(), false, false, f.error()));
        out.sort(Comparator.comparing(PluginInfo::id));
        return out;
    }

    public synchronized void setEnabled(String id, boolean value) {
        Snapshot s = snapshot;
        if (id != null && id.startsWith(PluginLoader.FAILED_ID_PREFIX)) {
            throw new IllegalArgumentException("Plugin jar " + id.substring(PluginLoader.FAILED_ID_PREFIX.length())
                    + " failed to load, so it cannot be enabled or disabled. Fix or remove the jar.");
        }
        boolean known = s.entries().stream().anyMatch(e -> e.id().equals(id));
        if (!known) throw new IllegalArgumentException("Unknown plugin id: " + id);
        stateRepo.save(new PluginState(id, value));
        synchronized (enabled) {
            enabled.put(id, value);
        }
    }
}
