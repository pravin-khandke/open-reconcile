package com.openreconcile.profile;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores output profiles and refuses invalid ones with an IllegalArgumentException that lists every problem.
 * The admin API (a later task) only adds controllers on top of this.
 */
@Service
public class OutputProfileService {
    public static final Set<String> DELIMITERS = Set.of(",", ";", "\t", "|");
    public static final Set<String> ENCODINGS = Set.of("UTF-8", "ISO-8859-1", "windows-1252", "UTF-16LE");
    public static final int MAX_COLUMNS = 50;
    private static final Pattern DATE_PATTERN = Pattern.compile("[yMd][yMd\\-/. ,]*");

    private final OutputProfileRepository repository;

    public OutputProfileService(OutputProfileRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public OutputProfile create(OutputProfile profile) {
        validate(profile);
        if (repository.existsByNameIgnoreCase(profile.getName().trim())) throw invalid(List.of("name is already used (names ignore case)"));
        return save(profile);
    }

    @Transactional
    public OutputProfile update(OutputProfile profile) {
        validate(profile);
        if (profile.getId() == null || !repository.existsById(profile.getId())) throw invalid(List.of("profile does not exist"));
        if (repository.existsByNameIgnoreCaseAndIdNot(profile.getName().trim(), profile.getId())) {
            throw invalid(List.of("name is already used (names ignore case)"));
        }
        return save(profile);
    }

    private OutputProfile save(OutputProfile profile) {
        profile.setName(profile.getName().trim());
        try {
            return repository.saveAndFlush(profile);
        } catch (DataIntegrityViolationException e) {
            throw invalid(List.of("name is already used (names ignore case)"));
        }
    }

    @Transactional(readOnly = true)
    public Optional<OutputProfile> findById(Long id) {
        return repository.findById(id);
    }

    @Transactional(readOnly = true)
    public List<OutputProfile> list() {
        return repository.findAll();
    }

    /** Throws IllegalArgumentException listing every problem. Run on save and again before every export. */
    public void validate(OutputProfile p) {
        List<String> errors = new ArrayList<>();
        String name = p.getName();
        if (name == null || name.isBlank()) errors.add("name is required");
        else if (name.length() > 128) errors.add("name must be at most 128 characters");
        else if (hasControl(name)) errors.add("name must not contain control characters");
        if (p.getFormat() == null) errors.add("format is required (CSV, XLS or XLSX)");
        boolean csv = p.getFormat() == ProfileFormat.CSV;
        if (csv) {
            if (p.getDelimiter() == null || !DELIMITERS.contains(p.getDelimiter())) {
                errors.add("delimiter must be one of comma, semicolon, tab or pipe");
            }
            if (p.getEncoding() == null || !ENCODINGS.contains(p.getEncoding())) {
                errors.add("encoding must be one of " + String.join(", ", new java.util.TreeSet<>(ENCODINGS)));
            } else if (p.isUtf8Bom() && !p.getEncoding().equals("UTF-8") && !p.getEncoding().equals("UTF-16LE")) {
                errors.add("bom is only allowed with UTF-8 or UTF-16LE");
            }
        }
        if (p.getDecimalSeparator() == null || !(p.getDecimalSeparator().equals(".") || p.getDecimalSeparator().equals(","))) {
            errors.add("decimal separator must be '.' or ','");
        } else if (csv && p.getDelimiter() != null && p.getDelimiter().equals(p.getDecimalSeparator())) {
            errors.add("decimal separator must differ from the delimiter (amounts would be split)");
        }
        String df = p.getDateFormat();
        if (df == null || df.isBlank() || df.length() > 64 || !DATE_PATTERN.matcher(df).matches() || !formats(df)) {
            errors.add("date format must be a pattern of y, M and d with separators - . / space comma, such as yyyy-MM-dd");
        }
        validateColumns(p.getColumns(), errors);
        if (!errors.isEmpty()) throw invalid(errors);
    }

    private static boolean formats(String pattern) {
        try {
            DateTimeFormatter.ofPattern(pattern, java.util.Locale.ROOT).format(LocalDate.of(2025, 1, 5));
            return true;
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            return false;
        }
    }

    private static void validateColumns(List<ColumnSpec> columns, List<String> errors) {
        if (columns == null || columns.isEmpty()) {
            errors.add("columns must not be empty");
            return;
        }
        if (columns.size() > MAX_COLUMNS) errors.add("columns must be at most " + MAX_COLUMNS);
        Set<String> labels = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnSpec c = columns.get(i);
            String at = "column " + (i + 1);
            if (c == null) {
                errors.add(at + " is empty");
                continue;
            }
            try {
                c.exportField();
            } catch (IllegalArgumentException e) {
                errors.add(at + ": " + e.getMessage());
            }
            String label = c.label();
            if (label == null || label.isBlank()) errors.add(at + ": label is required");
            else if (label.length() > 100) errors.add(at + ": label must be at most 100 characters");
            else if (hasControl(label)) errors.add(at + ": label must not contain control characters");
            else if (!labels.add(label.trim().toLowerCase(java.util.Locale.ROOT))) errors.add(at + ": duplicate label '" + label + "'");
        }
    }

    private static boolean hasControl(String s) {
        return s.chars().anyMatch(c -> c < 0x20 || c == 0x7F);
    }

    private static IllegalArgumentException invalid(List<String> errors) {
        return new IllegalArgumentException("invalid output profile: " + String.join("; ", errors));
    }
}
