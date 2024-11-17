package com.openreconcile.plugin.api;

import java.io.InputStream;
import java.util.List;

/**
 * Turns one bank file into the application's common records. Implementations are discovered with
 * {@link java.util.ServiceLoader}, so a plugin jar lists its class in
 * {@code META-INF/services/com.openreconcile.plugin.api.FileTypePlugin}.
 *
 * <p>Plugins are not sandboxed. A plugin runs inside the application process with the same operating
 * system permissions as the application. It can read environment variables (including database
 * credentials), open files and network connections, and write to the database if it finds a way to.
 * The application hides its own classes from plugins and the API only lets a plugin return records,
 * but a plugin that wants to misbehave can. Review and approval of imported data holds only for plugins
 * that behave, so install only plugins you trust. A plugin must bundle its own libraries.
 *
 * <p>Stream ownership: the caller owns the {@code InputStream} passed to {@link #parse} and closes it.
 * A plugin must not close it.
 */
public interface FileTypePlugin {
    /** Stable unique id, for example {@code nacha}. Two plugins with the same id cannot both load. */
    String id();

    /** Human readable name shown in the admin plugin list. */
    String name();

    String version();

    /** File name endings this plugin reads, for example {@code ".ach"}. Shown in the admin plugin list. */
    default List<String> fileTypes() {
        return List.of();
    }

    /**
     * True when this plugin can read the file. Look at the file name and the first bytes only and answer
     * quickly: the application gives up on a plugin that takes more than a few seconds.
     */
    boolean supports(FileSample sample);

    ParseResult parse(InputStream in, ParseContext ctx) throws ParseException;
}
