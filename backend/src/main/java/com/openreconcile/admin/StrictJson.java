package com.openreconcile.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Strict parsing of admin request bodies: unknown fields, duplicate keys, trailing text, nulls for primitives and
 * wrongly typed values are all refused with a 400. (The application wide mapper ignores unknown fields.)
 */
public final class StrictJson {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature());

    private StrictJson() {}

    public static <T> T read(JsonNode node, Class<T> type) {
        if (node == null || !node.isObject()) throw bad();
        try {
            return MAPPER.treeToValue(node, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw bad();
        }
    }

    public static <T> T read(byte[] bytes, Class<T> type) {
        try {
            return MAPPER.readValue(bytes, type);
        } catch (java.io.IOException | IllegalArgumentException e) {
            throw bad();
        }
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    private static AdminException bad() {
        return new AdminException(400, "INVALID", "the JSON is not valid or has unknown, duplicate or mistyped fields");
    }
}
