package com.openreconcile.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ingest.RequireAjaxHeader;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewModels.EditRequest;
import com.openreconcile.review.ReviewModels.LinkRequest;
import com.openreconcile.review.ReviewModels.UnmatchedRequest;
import com.openreconcile.review.ReviewModels.VersionRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The review API for ADMIN and REVIEWER users (see SecurityConfig). Every state changing call needs the
 * {@code X-Requested-With: XMLHttpRequest} header because CSRF protection is off. Nothing here exports.
 */
@RestController
@RequestMapping("/api/review")
public class ReviewController {
    /** Bodies are read strictly: an unknown or mistyped field is a 400, not silently ignored. */
    private static final ObjectMapper STRICT = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private final ReviewService service;
    private final ReviewImages images;

    ReviewController(ReviewService service, ReviewImages images) {
        this.service = service;
        this.images = images;
    }

    @GetMapping("/queue")
    public QueuePage queue(@RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "page", required = false) Integer page,
                           @RequestParam(name = "size", required = false) Integer size) {
        return service.queue(status, page, size);
    }

    @GetMapping("/payments/{id}")
    public PaymentDetail detail(@PathVariable("id") long id) {
        return service.detail(id);
    }

    @GetMapping(value = "/payments/{id}/image", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> image(@PathVariable("id") long id) {
        byte[] png = images.png(id);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .header("Cache-Control", "private, no-store").body(png);
    }

    @PutMapping("/payments/{id}")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail edit(@PathVariable("id") long id, @RequestBody JsonNode body, Authentication auth) {
        return service.edit(id, parse(body, EditRequest.class), auth.getName());
    }

    @PostMapping("/payments/{id}/links")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail link(@PathVariable("id") long id, @RequestBody JsonNode body, Authentication auth) {
        return service.link(id, parse(body, LinkRequest.class), auth.getName());
    }

    @DeleteMapping("/payments/{id}/links/{invoiceId}")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail unlink(@PathVariable("id") long id, @PathVariable("invoiceId") long invoiceId,
                                @RequestParam(name = "version", required = false) Long version, Authentication auth) {
        return service.unlink(id, invoiceId, version, auth.getName());
    }

    @PostMapping("/payments/{id}/approve")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail approve(@PathVariable("id") long id, @RequestBody(required = false) JsonNode body,
                                 Authentication auth) {
        return service.approve(id, parse(body, ApproveRequest.class), auth.getName());
    }

    @PostMapping("/payments/{id}/reopen")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail reopen(@PathVariable("id") long id, @RequestBody(required = false) JsonNode body,
                                Authentication auth) {
        VersionRequest v = parse(body, VersionRequest.class);
        return service.reopen(id, v == null ? null : v.version(), auth.getName());
    }

    private static <T> T parse(JsonNode body, Class<T> type) {
        if (body == null || body.isNull()) return null;
        try {
            return STRICT.treeToValue(body, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw ReviewException.badRequest("the request body has unknown or mistyped fields");
        }
    }

    @PostMapping("/payments/{id}/unmatched")
    @RequireAjaxHeader(multipart = false)
    public PaymentDetail unmatched(@PathVariable("id") long id, @RequestBody(required = false) JsonNode body,
                                   Authentication auth) {
        return service.unmatched(id, parse(body, UnmatchedRequest.class), auth.getName());
    }
}
