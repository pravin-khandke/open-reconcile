package com.openreconcile.plugin.api;

import java.util.Map;

/** Free-form options for one parse call, for example {@code currency} or {@code inputProfileId}. */
public record ParseContext(Map<String, String> options) {
    public ParseContext {
        options = options == null ? Map.of() : Map.copyOf(options);
    }

    public static ParseContext empty() {
        return new ParseContext(Map.of());
    }

    public String option(String key) {
        return options.get(key);
    }
}
