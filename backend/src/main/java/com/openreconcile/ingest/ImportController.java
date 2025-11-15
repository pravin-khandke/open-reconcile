package com.openreconcile.ingest;

import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.profile.InputProfileRepository;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Upload a bank or ledger file and follow its import. Any logged in user may use it. */
@RestController
@RequestMapping("/api/imports")
public class ImportController {
    public record PageResponse(List<ImportFileDto> content, int page, int size, long totalElements, int totalPages) {}

    public record ProfileItem(long id, String name, String format) {}

    private final ImportService service;
    private final ImportFileRepository files;
    private final InputProfileRepository inputProfiles;

    public ImportController(ImportService service, ImportFileRepository files, InputProfileRepository inputProfiles) {
        this.service = service;
        this.files = files;
        this.inputProfiles = inputProfiles;
    }

    /** Input profiles to choose from when uploading: id, name and format only. Any logged in user (the admin list is ADMIN only). */
    @GetMapping("/profiles")
    public List<ProfileItem> profiles() {
        return inputProfiles.findAll(Sort.by("name").ascending().and(Sort.by("id"))).stream()
                .map(p -> new ProfileItem(p.getId(), p.getName(), p.getFormat().name())).toList();
    }

    /**
     * Answers 202 at once with the QUEUED (or DUPLICATE) row. CSRF protection is off in this application, so
     * {@link AjaxHeaderInterceptor} requires the X-Requested-With header and a multipart content type before
     * this method runs.
     */
    @PostMapping
    @RequireAjaxHeader
    public ResponseEntity<?> upload(@RequestPart("file") MultipartFile file,
                                    @RequestParam(name = "inputProfileId", required = false) Long inputProfileId,
                                    @RequestParam(name = "currency", required = false) String currency,
                                    Authentication auth) throws IOException {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) return error(HttpStatus.BAD_REQUEST, "the file has no name");
        try {
            ImportFile saved = service.submit(name, file.getBytes(), Optional.ofNullable(inputProfileId),
                    Optional.ofNullable(currency), ImportSource.UPLOAD, auth.getName());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(ImportFileDto.of(saved));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (JobRunner.QueueFullException e) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    @GetMapping
    public PageResponse list(@RequestParam(name = "page", defaultValue = "0") int page,
                             @RequestParam(name = "size", defaultValue = "20") int size) {
        Page<ImportFile> p = files.findAll(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        return new PageResponse(p.getContent().stream().map(ImportFileDto::of).toList(), p.getNumber(), p.getSize(),
                p.getTotalElements(), p.getTotalPages());
    }

    /** A page or size that is not a number is the caller's mistake, not a server error. */
    @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> badParameter(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException e) {
        return error(HttpStatus.BAD_REQUEST, "the parameter " + e.getName() + " has the wrong type");
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> get(@PathVariable("id") long id) {
        return files.findById(id).<ResponseEntity<?>>map(f -> ResponseEntity.ok(ImportFileDto.of(f)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "import " + id + " not found"));
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", message));
    }
}
