package com.openreconcile.mapping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ingest.RequireAjaxHeader;
import com.openreconcile.mapping.MappingModels.MappingList;
import com.openreconcile.mapping.MappingModels.SaveMappingRequest;
import com.openreconcile.mapping.MappingModels.SaveMappingResponse;
import com.openreconcile.review.ReviewException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The payment mapping API. It lives under {@code /api/review}, so the security rules for admins and reviewers
 * cover it and state changing calls need the {@code X-Requested-With: XMLHttpRequest} header. The body is read
 * strictly: an unknown or mistyped field is a 400.
 */
@RestController
@RequestMapping("/api/review")
public class MappingController {
    private static final ObjectMapper STRICT = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private final CustomerMappingService mappings;

    public MappingController(CustomerMappingService mappings) {
        this.mappings = mappings;
    }

    /** Remembers the payer alias, the MICR or both of this payment for the chosen customer. */
    @PostMapping("/payments/{id}/mappings")
    @RequireAjaxHeader(multipart = false)
    public SaveMappingResponse save(@PathVariable("id") long id, @RequestBody JsonNode body, Authentication auth) {
        SaveMappingRequest request = parse(body);
        return mappings.saveForPayment(id, request, auth.getName());
    }

    /** Lists the saved mappings. */
    @GetMapping("/mappings")
    public MappingList list() {
        return mappings.list();
    }

    private static SaveMappingRequest parse(JsonNode body) {
        if (body == null || body.isNull()) throw ReviewException.badRequest("the request body is missing");
        try {
            return STRICT.treeToValue(body, SaveMappingRequest.class);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw ReviewException.badRequest("the request body has unknown or mistyped fields");
        }
    }
}
