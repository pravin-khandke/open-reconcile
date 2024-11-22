package com.openreconcile.ingest.plugin;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.plugin.api.FileTypePlugin;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;
import java.util.Set;
import java.util.function.Supplier;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Loads plugin jars from the PLUGIN_PATH folder. Each jar gets its own class loader. Its parent is a
 * filtering loader that shows only the JDK, the plugin-api classes and SLF4J, so a plugin bundles its own
 * libraries and cannot see Spring or other backend classes. A jar that cannot be loaded is kept as a
 * failed entry with an error message and never stops the application.
 *
 * <p>Plugins run inside this process with full JVM permissions. Only install plugins you trust.
 */
@Component
public class PluginLoader {
    private static final Logger log = LoggerFactory.getLogger(PluginLoader.class);
    /** Failed jars are listed as {@code jar:<file name>}. Plugin ids may not start with this. */
    static final String FAILED_ID_PREFIX = "jar:";
    private static final String SERVICE_FILE = "META-INF/services/" + FileTypePlugin.class.getName();

    /** A plugin instance with the identity it reported when it was loaded. */
    record LoadedPlugin(FileTypePlugin plugin, String id, String name, String version, List<String> fileTypes) {}

    /** One jar file in the plugin folder, loaded or failed. */
    static final class LoadedJar {
        private final Path path;
        private final long lastModified;
        private final long size;
        private final URLClassLoader loader;
        private final List<LoadedPlugin> plugins;
        private final String error;
        private volatile boolean closed;
        private int inFlight;
        private boolean closeRequested;
        private ExecutorService supportsExecutor;
        /** System.nanoTime() when the running supports() call started, 0 when none is running. */
        private volatile long supportsRunningSince;

        private LoadedJar(Path path, long lastModified, long size, URLClassLoader loader,
                          List<LoadedPlugin> plugins, String error) {
            this.path = path;
            this.lastModified = lastModified;
            this.size = size;
            this.loader = loader;
            this.plugins = plugins;
            this.error = error;
        }

        String fileName() { return path.getFileName().toString(); }

        /** Id of a jar that failed to load. Lives in its own namespace so it never equals a plugin id. */
        String failedId() {
            return FAILED_ID_PREFIX + fileName();
        }

        ClassLoader classLoader() { return loader; }
        List<LoadedPlugin> plugins() { return plugins; }
        String error() { return error; }
        boolean isClosed() { return closed; }

        boolean sameFile(long lastModified, long size) {
            return this.lastModified == lastModified && this.size == size;
        }

        /**
         * The one thread that runs supports() calls of this jar, created on first use. One thread per jar
         * means a stuck plugin can occupy at most one thread and never takes capacity from other plugins.
         * It is a daemon thread, so it cannot keep the JVM alive.
         */
        synchronized ExecutorService supportsExecutor() {
            if (closeRequested) throw new RejectedExecutionException("plugin jar " + fileName() + " is unloading");
            if (supportsExecutor == null) {
                ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS,
                        new LinkedBlockingQueue<>(), r -> {
                            Thread t = new Thread(r, "plugin-supports-" + fileName());
                            t.setDaemon(true);
                            return t;
                        });
                pool.allowCoreThreadTimeOut(true); // an idle jar holds no thread
                supportsExecutor = pool;
            }
            return supportsExecutor;
        }

        void supportsStarted() { supportsRunningSince = System.nanoTime(); }

        void supportsFinished() { supportsRunningSince = 0; }

        /** True when a supports() call of this jar has been running longer than the limit. */
        boolean supportsStuck(long timeoutMillis) {
            long since = supportsRunningSince;
            return since != 0 && System.nanoTime() - since > timeoutMillis * 1_000_000L;
        }

        /** Marks a call into the plugin as started. False when the jar was already unloaded. */
        synchronized boolean acquire() {
            if (closed || closeRequested) return false;
            inFlight++;
            return true;
        }

        void release() {
            boolean closeNow;
            synchronized (this) {
                inFlight--;
                closeNow = closeRequested && inFlight == 0;
            }
            if (closeNow) doClose();
        }

        /** Closes the class loader now, or as soon as the last call into the plugin has finished. */
        void close() {
            synchronized (this) {
                closeRequested = true;
                if (supportsExecutor != null) supportsExecutor.shutdownNow();
                if (inFlight > 0) return;
            }
            doClose();
        }

        /**
         * A call that ignores interruption keeps its daemon thread running until it returns on its own.
         * The loader then closes as soon as that call finishes (see release()).
         */
        private void doClose() {
            closed = true;
            if (loader != null) {
                try {
                    loader.close();
                } catch (IOException e) {
                    log.warn("Could not close class loader of plugin jar {}: {}", fileName(), e.toString());
                }
            }
        }
    }

    private final Supplier<String> pathSupplier;
    private final ClassLoader parent = new PluginParentLoader(PluginLoader.class.getClassLoader());
    private List<LoadedJar> jars = List.of();

    @Autowired
    public PluginLoader(SettingsService settings) {
        this(() -> settings.get(SettingKey.PLUGIN_PATH));
    }

    PluginLoader(Supplier<String> pathSupplier) {
        this.pathSupplier = pathSupplier;
    }

    synchronized List<LoadedJar> snapshot() {
        return jars;
    }

    /**
     * Re-reads the plugin folder. Unchanged jars keep their class loader and plugin instances, new or
     * changed jars are loaded, removed jars are dropped and their class loaders closed.
     *
     * @param reservedIds ids that jar plugins may not use, for example the built-in plugins
     */
    synchronized List<LoadedJar> reload(Set<String> reservedIds) {
        List<Path> files;
        try {
            files = listJars();
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read the plugin folder, keeping the current plugins: {}", e.toString());
            return jars;
        }
        Map<String, LoadedJar> old = new LinkedHashMap<>();
        for (LoadedJar j : jars) old.put(j.fileName(), j);

        Set<String> seen = new HashSet<>(reservedIds);
        List<LoadedJar> next = new ArrayList<>();
        for (Path file : files) {
            String name = file.getFileName().toString();
            LoadedJar j = old.remove(name);
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(file, BasicFileAttributes.class);
            } catch (IOException e) {
                if (j != null) j.close();
                j = failed(file, 0, 0, "cannot read file: " + e);
                log.warn("Plugin jar {} not loaded: {}", name, j.error());
                next.add(j);
                continue;
            }
            long mtime = attrs.lastModifiedTime().toMillis();
            boolean keep = j != null && j.error() == null && j.sameFile(mtime, attrs.size());
            if (!keep) {
                if (j != null) j.close();
                j = loadJar(file, mtime, attrs.size());
            }
            if (j.error() == null) {
                Set<String> dups = new HashSet<>();
                for (LoadedPlugin p : j.plugins()) if (!seen.add(p.id())) dups.add(p.id());
                if (!dups.isEmpty()) {
                    j.close();
                    j = failed(file, mtime, attrs.size(), "duplicate plugin id " + dups
                            + ", already provided by another plugin");
                    log.warn("Plugin jar {} not loaded: {}", name, j.error());
                }
            }
            next.add(j);
        }
        for (LoadedJar removed : old.values()) {
            removed.close();
            log.info("Plugin jar {} was removed and has been unloaded", removed.fileName());
        }
        jars = List.copyOf(next);
        return jars;
    }

    private List<Path> listJars() throws IOException {
        String configured = pathSupplier.get();
        Path dir = Path.of(configured == null || configured.isBlank()
                ? SettingKey.PLUGIN_PATH.defaultValue() : configured);
        if (!Files.isDirectory(dir)) {
            log.info("Plugin folder {} does not exist, no plugins loaded from it", dir);
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    private LoadedJar loadJar(Path file, long mtime, long size) {
        String name = file.getFileName().toString();
        URLClassLoader loader = null;
        try {
            try (JarFile jf = new JarFile(file.toFile())) {
                if (jf.getEntry(SERVICE_FILE) == null) {
                    return failedLogged(file, mtime, size, "no " + SERVICE_FILE + " entry in the jar");
                }
            } catch (IOException e) {
                return failedLogged(file, mtime, size, "not a readable jar file: " + e.getMessage());
            }
            loader = new URLClassLoader(new URL[] {file.toUri().toURL()}, parent);
            final URLClassLoader own = loader;
            List<LoadedPlugin> found = new ArrayList<>();
            ServiceLoader.load(FileTypePlugin.class, own).stream()
                    .filter(p -> p.type().getClassLoader() == own)
                    .forEach(p -> {
                        FileTypePlugin plugin = p.get();
                        String id = plugin.id();
                        if (id == null || id.isBlank()) throw new IllegalStateException("plugin id is blank");
                        if (id.startsWith(FAILED_ID_PREFIX)) {
                            throw new IllegalStateException("plugin id may not start with '" + FAILED_ID_PREFIX + "'");
                        }
                        List<String> types;
                        try {
                            List<String> declared = plugin.fileTypes();
                            types = declared == null ? List.of() : List.copyOf(declared);
                        } catch (RuntimeException e) {
                            types = List.of();
                        }
                        found.add(new LoadedPlugin(plugin, id, plugin.name(), plugin.version(), types));
                    });
            if (found.isEmpty()) {
                own.close();
                return failedLogged(file, mtime, size, "the service file lists no usable FileTypePlugin");
            }
            Set<String> ids = new HashSet<>();
            for (LoadedPlugin p : found) {
                if (!ids.add(p.id())) throw new IllegalStateException("duplicate plugin id " + p.id() + " in one jar");
            }
            for (LoadedPlugin p : found) {
                log.info("Loaded plugin {} version {} from {}", p.id(), p.version(), name);
            }
            return new LoadedJar(file, mtime, size, loader, List.copyOf(found), null);
        } catch (Throwable t) {
            if (GuardedPlugin.isFatal(t)) throw (Error) t;
            if (loader != null) {
                try {
                    loader.close();
                } catch (IOException ignored) {
                    // nothing more to do
                }
            }
            return failedLogged(file, mtime, size, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private LoadedJar failedLogged(Path file, long mtime, long size, String error) {
        log.warn("Plugin jar {} not loaded: {}", file.getFileName(), error);
        return failed(file, mtime, size, error);
    }

    private static LoadedJar failed(Path file, long mtime, long size, String error) {
        return new LoadedJar(file, mtime, size, null, List.of(), error);
    }

    @PreDestroy
    synchronized void shutdown() {
        for (LoadedJar j : jars) j.close();
        jars = List.of();
    }
}
