package com.openreconcile.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "import_file")
public class ImportFile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 64, unique = true)
    private String sha256;

    @Column(nullable = false, length = 32)
    private String kind;

    @Column(nullable = false, length = 32)
    private String status;

    protected ImportFile() {}

    public ImportFile(String name, String sha256, String kind, String status) {
        this.name = name;
        this.sha256 = sha256;
        this.kind = kind;
        this.status = status;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getSha256() { return sha256; }
    public String getKind() { return kind; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}
