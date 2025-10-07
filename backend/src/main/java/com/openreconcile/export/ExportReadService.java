package com.openreconcile.export;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read only lists for the export screen. Names and counts only: no columns, delimiters, encodings or server paths. */
@Service
public class ExportReadService {
    public static final int MAX_PAGE_SIZE = 100;

    public record ProfileItem(long id, String name, String format) {}

    public record BatchItem(long id, String profileName, String fileName, int rows, int payments, OffsetDateTime createdAt,
                            String createdBy, boolean reExport, boolean published, Long sourceBatchId) {}

    public record BatchPage(List<BatchItem> content, int page, int size, long totalElements, int totalPages) {}

    public record Ready(long approvedPayments, long approvedAllocations) {}

    private final JdbcTemplate jdbc;

    public ExportReadService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<ProfileItem> profiles() {
        return jdbc.query("SELECT id, name, format FROM output_profile ORDER BY lower(name), id",
                (rs, i) -> new ProfileItem(rs.getLong(1), rs.getString(2), rs.getString(3)));
    }

    @Transactional(readOnly = true)
    public BatchPage batches(int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        long total = jdbc.queryForObject("SELECT count(*) FROM export_batch", Long.class);
        List<BatchItem> rows = jdbc.query(
                "SELECT b.id, o.name, b.file_name, b.row_count, b.payment_count, b.created_at, b.created_by, b.re_export,"
                        + " b.published, b.source_batch_id FROM export_batch b JOIN output_profile o ON o.id = b.profile_id"
                        + " ORDER BY b.created_at DESC, b.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new BatchItem(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5),
                        rs.getObject(6, OffsetDateTime.class), rs.getString(7), rs.getBoolean(8), rs.getBoolean(9),
                        rs.getObject(10, Long.class)),
                s, (long) p * s);
        return new BatchPage(rows, p, s, total, (int) ((total + s - 1) / s));
    }

    /** What a normal export would write now: APPROVED payments that have a CONFIRMED allocation, and those allocations. */
    @Transactional(readOnly = true)
    public Ready ready() {
        long payments = jdbc.queryForObject("SELECT count(*) FROM payment p WHERE p.status = 'APPROVED' AND EXISTS"
                + " (SELECT 1 FROM allocation a WHERE a.payment_id = p.id AND a.status = 'CONFIRMED')", Long.class);
        long allocations = jdbc.queryForObject("SELECT count(*) FROM allocation a JOIN payment p ON p.id = a.payment_id"
                + " WHERE p.status = 'APPROVED' AND a.status = 'CONFIRMED'", Long.class);
        return new Ready(payments, allocations);
    }
}
