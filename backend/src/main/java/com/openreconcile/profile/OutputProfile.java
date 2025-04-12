package com.openreconcile.profile;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Describes the file written for an ERP import. The delimiter, encoding, BOM and decimal separator only apply
 * to CSV. The flag {@code utf8Bom} (column utf8_bom) writes a byte order mark for UTF-8 (EF BB BF) and for UTF-16LE
 * (FF FE) and is refused for the other encodings. Dates use {@code dateFormat} (a java.time pattern made of y, M, d and separators) as text in CSV and
 * as the cell number format in XLS and XLSX.
 */
@Entity
@Table(name = "output_profile")
public class OutputProfile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProfileFormat format;

    @Column(length = 1)
    private String delimiter;

    @Column(name = "has_header", nullable = false)
    private boolean header;

    @Column(name = "date_format", nullable = false)
    private String dateFormat;

    @Column(nullable = false)
    private String encoding = "UTF-8";

    @Column(name = "utf8_bom", nullable = false)
    private boolean utf8Bom = false;

    @Column(name = "decimal_separator", nullable = false, length = 1)
    private String decimalSeparator = ".";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private List<ColumnSpec> columns = new ArrayList<>();

    @Version
    private Long version;

    protected OutputProfile() {}

    public OutputProfile(String name, ProfileFormat format, String delimiter, boolean header, String dateFormat,
                         String encoding, List<ColumnSpec> columns) {
        this.name = name;
        this.format = format;
        this.delimiter = delimiter;
        this.header = header;
        this.dateFormat = dateFormat;
        this.encoding = encoding;
        this.columns = columns == null ? new ArrayList<>() : new ArrayList<>(columns);
    }

    public Long getId() { return id; }
    public Long getVersion() { return version; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public ProfileFormat getFormat() { return format; }
    public void setFormat(ProfileFormat format) { this.format = format; }
    public String getDelimiter() { return delimiter; }
    public void setDelimiter(String delimiter) { this.delimiter = delimiter; }
    public boolean isHeader() { return header; }
    public void setHeader(boolean header) { this.header = header; }
    public String getDateFormat() { return dateFormat; }
    public void setDateFormat(String dateFormat) { this.dateFormat = dateFormat; }
    public String getEncoding() { return encoding; }
    public void setEncoding(String encoding) { this.encoding = encoding; }
    public boolean isUtf8Bom() { return utf8Bom; }
    public void setUtf8Bom(boolean utf8Bom) { this.utf8Bom = utf8Bom; }
    public String getDecimalSeparator() { return decimalSeparator; }
    public void setDecimalSeparator(String decimalSeparator) { this.decimalSeparator = decimalSeparator; }
    public List<ColumnSpec> getColumns() { return columns; }
    public void setColumns(List<ColumnSpec> columns) { this.columns = columns == null ? new ArrayList<>() : new ArrayList<>(columns); }
}
