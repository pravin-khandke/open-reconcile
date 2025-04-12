package com.openreconcile.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.admin.AdminException;
import com.openreconcile.admin.StrictJson;
import com.openreconcile.ingest.RequireAjaxHeader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Admin CRUD for input and output profiles, and their import and export as JSON files. Every body is parsed strictly,
 * validated like a normal save and never executed. Imported files are capped at {@value #MAX_FILE_BYTES} bytes.
 */
@RestController
@RequestMapping("/api/admin")
public class ProfileController {
    public static final int MAX_FILE_BYTES = 256 * 1024;

    public record InputBody(String name, String kind, String format, String delimiter, Boolean hasHeader, String dateFormat,
                            Map<String, String> columnMap, Long version) {}

    public record OutputBody(String name, String format, String delimiter, Boolean header, String dateFormat, String encoding,
                             Boolean utf8Bom, String decimalSeparator, List<OutputProfileSpec.Column> columns, Long version) {}

    private final ProfileAdminService service;

    public ProfileController(ProfileAdminService service) {
        this.service = service;
    }

    // ---- input profiles ----

    @GetMapping("/input-profiles")
    public List<ProfileViews.Input> listInputs() {
        return service.listInputs();
    }

    @GetMapping("/input-profiles/{id}")
    public ProfileViews.Input getInput(@PathVariable long id) {
        return service.getInput(id);
    }

    @PostMapping(value = "/input-profiles", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ResponseEntity<ProfileViews.Input> createInput(@RequestBody JsonNode node, Authentication auth) {
        InputBody b = StrictJson.read(node, InputBody.class);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createInput(inputSpec(b), auth.getName(), false));
    }

    @PutMapping(value = "/input-profiles/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ProfileViews.Input updateInput(@PathVariable long id, @RequestBody JsonNode node, Authentication auth) {
        InputBody b = StrictJson.read(node, InputBody.class);
        return service.updateInput(id, b.version(), inputSpec(b), auth.getName());
    }

    @DeleteMapping("/input-profiles/{id}")
    @RequireAjaxHeader(multipart = false)
    public Map<String, String> deleteInput(@PathVariable long id, Authentication auth) {
        service.deleteInput(id, auth.getName());
        return Map.of("status", "deleted");
    }

    @GetMapping("/input-profiles/{id}/export")
    public ResponseEntity<byte[]> exportInput(@PathVariable long id) throws IOException {
        ProfileViews.Input v = service.getInput(id);
        ProfileViews.InputFile f = new ProfileViews.InputFile(ProfileAdminService.SCHEMA_VERSION, ProfileAdminService.INPUT_TYPE, v.name(),
                v.kind(), v.format(), v.delimiter(), v.hasHeader(), v.dateFormat(), sortedColumnMap(v.columnMap()));
        return file(f, v.name(), "input-profile");
    }

    @PostMapping("/input-profiles/import")
    @RequireAjaxHeader
    public ResponseEntity<ProfileViews.Input> importInput(@RequestPart("file") MultipartFile file,
                                                          @RequestParam(name = "rename", defaultValue = "false") boolean rename,
                                                          Authentication auth) throws IOException {
        ProfileViews.InputFile f = StrictJson.read(bytesOf(file), ProfileViews.InputFile.class);
        checkHeader(f.schemaVersion(), f.type(), ProfileAdminService.INPUT_TYPE);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createInput(f.spec(), auth.getName(), rename));
    }

    // ---- output profiles ----

    @GetMapping("/output-profiles")
    public List<ProfileViews.Output> listOutputs() {
        return service.listOutputs();
    }

    @GetMapping("/output-profiles/{id}")
    public ProfileViews.Output getOutput(@PathVariable long id) {
        return service.getOutput(id);
    }

    @PostMapping(value = "/output-profiles", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ResponseEntity<ProfileViews.Output> createOutput(@RequestBody JsonNode node, Authentication auth) {
        OutputBody b = StrictJson.read(node, OutputBody.class);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createOutput(outputSpec(b), auth.getName(), false));
    }

    @PutMapping(value = "/output-profiles/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequireAjaxHeader(multipart = false)
    public ProfileViews.Output updateOutput(@PathVariable long id, @RequestBody JsonNode node, Authentication auth) {
        OutputBody b = StrictJson.read(node, OutputBody.class);
        return service.updateOutput(id, b.version(), outputSpec(b), auth.getName());
    }

    @DeleteMapping("/output-profiles/{id}")
    @RequireAjaxHeader(multipart = false)
    public Map<String, String> deleteOutput(@PathVariable long id, Authentication auth) {
        service.deleteOutput(id, auth.getName());
        return Map.of("status", "deleted");
    }

    @GetMapping("/output-profiles/{id}/export")
    public ResponseEntity<byte[]> exportOutput(@PathVariable long id) throws IOException {
        ProfileViews.Output v = service.getOutput(id);
        ProfileViews.OutputFile f = new ProfileViews.OutputFile(ProfileAdminService.SCHEMA_VERSION, ProfileAdminService.OUTPUT_TYPE, v.name(),
                v.format(), v.delimiter(), v.header(), v.dateFormat(), v.encoding(), v.utf8Bom(), v.decimalSeparator(), v.columns());
        return file(f, v.name(), "output-profile");
    }

    @PostMapping("/output-profiles/import")
    @RequireAjaxHeader
    public ResponseEntity<ProfileViews.Output> importOutput(@RequestPart("file") MultipartFile file,
                                                            @RequestParam(name = "rename", defaultValue = "false") boolean rename,
                                                            Authentication auth) throws IOException {
        ProfileViews.OutputFile f = StrictJson.read(bytesOf(file), ProfileViews.OutputFile.class);
        checkHeader(f.schemaVersion(), f.type(), ProfileAdminService.OUTPUT_TYPE);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createOutput(f.spec(), auth.getName(), rename));
    }

    // ---- helpers ----

    private static InputProfileSpec inputSpec(InputBody b) {
        return new InputProfileSpec(b.name(), b.kind(), b.format(), b.delimiter(), b.hasHeader(), b.dateFormat(), b.columnMap());
    }

    private static OutputProfileSpec outputSpec(OutputBody b) {
        return new OutputProfileSpec(b.name(), b.format(), b.delimiter(), b.header(), b.dateFormat(), b.encoding(), b.utf8Bom(),
                b.decimalSeparator(), b.columns());
    }

    private static Map<String, String> sortedColumnMap(Map<String, String> m) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (CanonicalField f : CanonicalField.values()) if (m.containsKey(f.name())) out.put(f.name(), m.get(f.name()));
        return out;
    }

    private static byte[] bytesOf(MultipartFile file) throws IOException {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new AdminException(413, "TOO_LARGE", "the profile file is too large, the limit is " + MAX_FILE_BYTES + " bytes");
        }
        if (file.isEmpty()) throw new AdminException(400, "INVALID", "the profile file is empty");
        return file.getBytes();
    }

    private static void checkHeader(Integer schemaVersion, String type, String expectedType) {
        if (schemaVersion == null) throw AdminException.invalid(Map.of("schemaVersion", "schemaVersion is required"));
        if (schemaVersion != ProfileAdminService.SCHEMA_VERSION) {
            throw AdminException.invalid(Map.of("schemaVersion", "unsupported schemaVersion " + schemaVersion + ", this server reads version "
                    + ProfileAdminService.SCHEMA_VERSION));
        }
        if (!expectedType.equals(type)) throw AdminException.invalid(Map.of("type", "type must be " + expectedType));
    }

    private static ResponseEntity<byte[]> file(Object content, String name, String kind) throws IOException {
        byte[] bytes = StrictJson.mapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(content);
        String filename = slug(name) + "." + kind + ".json";
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(bytes);
    }

    static String slug(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 60) s = s.substring(0, 60).replaceAll("-+$", "");
        return s.isEmpty() ? "profile" : s;
    }
}
