package com.openreconcile.profile;

import jakarta.persistence.*;
import java.util.LinkedHashMap;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Describes how to read one kind of tabular file. When {@code hasHeader} is true the column map
 * values are header names (matched ignoring case and surrounding spaces). When it is false they
 * are 1-based column numbers such as "3".
 */
@Entity
@Table(name = "input_profile")
public class InputProfile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProfileKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProfileFormat format;

    @Column(length = 1)
    private String delimiter;

    @Column(name = "has_header", nullable = false)
    private boolean hasHeader;

    @Column(name = "date_format", nullable = false)
    private String dateFormat;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "column_map", nullable = false, columnDefinition = "jsonb")
    private Map<CanonicalField, String> columnMap = new LinkedHashMap<>();

    @Version
    private Long version;

    protected InputProfile() {}

    public InputProfile(String name, ProfileKind kind, ProfileFormat format, String delimiter,
                        boolean hasHeader, String dateFormat, Map<CanonicalField, String> columnMap) {
        this.name = name;
        this.kind = kind;
        this.format = format;
        this.delimiter = delimiter;
        this.hasHeader = hasHeader;
        this.dateFormat = dateFormat;
        this.columnMap = new LinkedHashMap<>(columnMap);
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public ProfileKind getKind() { return kind; }
    public ProfileFormat getFormat() { return format; }
    public String getDelimiter() { return delimiter; }
    public boolean isHasHeader() { return hasHeader; }
    public String getDateFormat() { return dateFormat; }
    public Map<CanonicalField, String> getColumnMap() { return columnMap; }
    public Long getVersion() { return version; }
    public void setName(String name) { this.name = name; }
    public void setKind(ProfileKind kind) { this.kind = kind; }
    public void setFormat(ProfileFormat format) { this.format = format; }
    public void setDelimiter(String delimiter) { this.delimiter = delimiter; }
    public void setHasHeader(boolean hasHeader) { this.hasHeader = hasHeader; }
    public void setDateFormat(String dateFormat) { this.dateFormat = dateFormat; }
    public void setColumnMap(Map<CanonicalField, String> columnMap) { this.columnMap = new LinkedHashMap<>(columnMap); }
}
