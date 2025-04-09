package com.openreconcile.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Builds the JSON text of an audit row: plain facts and {from, to} pairs for the fields that really changed. Never secrets. */
public final class AuditDetails {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, Object> fields = new LinkedHashMap<>();
    private boolean changed;

    public static AuditDetails of() {
        return new AuditDetails();
    }

    /** A plain fact, such as the name of a created entity. */
    public AuditDetails put(String name, Object value) {
        fields.put(name, value);
        return this;
    }

    /** Recorded only when the value differs. */
    public AuditDetails change(String name, Object from, Object to) {
        if (!Objects.equals(from, to)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", from);
            m.put("to", to);
            fields.put(name, m);
            changed = true;
        }
        return this;
    }

    public boolean hasChanges() {
        return changed;
    }

    public String json() {
        try {
            return MAPPER.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("audit detail could not be written");
        }
    }
}
