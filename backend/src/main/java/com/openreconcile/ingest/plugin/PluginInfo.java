package com.openreconcile.ingest.plugin;

/**
 * One row of the admin plugin list. A jar that failed to load has {@code enabled} false, a
 * {@code loadError} and an id taken from the jar file name.
 */
public record PluginInfo(String id, String name, String version, boolean builtin, boolean enabled,
                         String loadError) {}
