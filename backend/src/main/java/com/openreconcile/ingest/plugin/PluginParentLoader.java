package com.openreconcile.ingest.plugin;

import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;

/**
 * The parent of every plugin class loader. It lets a plugin see only the JDK, the plugin API and SLF4J.
 * Every other class, including Spring, JDBC drivers, POI and the rest of the backend, is invisible, so a
 * plugin has to bundle the libraries it needs.
 *
 * <p>This is a convenience that keeps plugins and the backend from clashing over library versions. It
 * is not a security boundary: a plugin still runs in the same process and can read environment variables,
 * open files and open network connections.
 */
final class PluginParentLoader extends ClassLoader {
    private static final String[] JDK_PREFIXES = {"java.", "javax.", "jdk."};
    private static final String[] SHARED_PREFIXES = {"com.openreconcile.plugin.api.", "org.slf4j."};

    private final ClassLoader shared;

    PluginParentLoader(ClassLoader shared) {
        super(ClassLoader.getPlatformClassLoader());
        this.shared = shared;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        for (String prefix : JDK_PREFIXES) {
            if (name.startsWith(prefix)) return super.loadClass(name, resolve);
        }
        for (String prefix : SHARED_PREFIXES) {
            if (name.startsWith(prefix)) {
                Class<?> c = shared.loadClass(name);
                if (resolve) resolveClass(c);
                return c;
            }
        }
        throw new ClassNotFoundException(name);
    }

    /** No resources from the backend: this also keeps ServiceLoader from reading the backend's service files. */
    @Override
    public URL getResource(String name) {
        return null;
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        return Collections.emptyEnumeration();
    }
}
