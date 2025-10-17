package com.openreconcile.mapping;

import java.time.Instant;
import java.util.List;

/** Request and response bodies of the payment mapping API. */
public final class MappingModels {
    private MappingModels() {}

    /** What the reviewer chose to remember after linking a payment by hand. */
    public record SaveMappingRequest(Long customerId, Boolean saveMicr, Boolean saveAlias) {}

    public record SavedMapping(long id, String kind, String value, String key) {}

    public record SaveMappingResponse(long paymentId, long customerId, String customerName,
                                      List<SavedMapping> mappings) {}

    public record MappingEntry(long id, long customerId, String customerName, String kind, String value, String key,
                               String createdBy, Instant createdAt) {}

    public record MappingList(List<MappingEntry> aliases, List<MappingEntry> micr) {}
}
