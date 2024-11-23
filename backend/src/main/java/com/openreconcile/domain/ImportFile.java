package com.openreconcile.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * One import attempt. Status values: QUEUED, RUNNING, DONE, FAILED, DUPLICATE. A hash may be held by only
 * one QUEUED, RUNNING or DONE row (partial unique index), so a DUPLICATE attempt is a separate row.
 */
@Entity
@Table(name = "import_file")
public class ImportFile {
    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    public static final String DUPLICATE = "DUPLICATE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(name = "original_name", nullable = false)
    private String originalName;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(nullable = false, length = 32)
    private String kind;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "stored_path", columnDefinition = "text")
    private String storedPath;

    @Column(columnDefinition = "text")
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "rows_imported")
    private Integer rowsImported;

    @Column(name = "rows_skipped")
    private Integer rowsSkipped;

    @Column(name = "input_profile_id")
    private Long inputProfileId;

    @Column(length = 3)
    private String currency;

    @Column(name = "duplicate_of")
    private Long duplicateOf;

    @Column(length = 16)
    private String source;

    protected ImportFile() {}

    public ImportFile(String name, String sha256, String kind, String status) {
        this.name = name;
        this.originalName = name;
        this.sha256 = sha256;
        this.kind = kind;
        this.status = status;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }
    public String getSha256() { return sha256; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getStoredPath() { return storedPath; }
    public void setStoredPath(String storedPath) { this.storedPath = storedPath; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Integer getRowsImported() { return rowsImported; }
    public void setRowsImported(Integer rowsImported) { this.rowsImported = rowsImported; }
    public Integer getRowsSkipped() { return rowsSkipped; }
    public void setRowsSkipped(Integer rowsSkipped) { this.rowsSkipped = rowsSkipped; }
    public Long getInputProfileId() { return inputProfileId; }
    public void setInputProfileId(Long inputProfileId) { this.inputProfileId = inputProfileId; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public Long getDuplicateOf() { return duplicateOf; }
    public void setDuplicateOf(Long duplicateOf) { this.duplicateOf = duplicateOf; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
