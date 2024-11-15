package com.openreconcile.plugin.api;

import java.io.InputStream;
import java.util.List;

/**
 * Turns one bank file into the application's common records. Implementations are discovered with
 * {@link java.util.ServiceLoader}, so a plugin jar lists its class in
 * {@code META-INF/services/com.openreconcile.plugin.api.FileTypePlugin}.
 *
 * <p>A plugin can only return records. It gets no database access and cannot approve anything.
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

    /** True when this plugin can read the file. Look at the file name and the first bytes only. */
    boolean supports(FileSample sample);

    ParseResult parse(InputStream in, ParseContext ctx) throws ParseException;
}
