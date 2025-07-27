package com.openreconcile.profile;

import java.util.List;
import java.util.Map;

/** API shapes of profiles. The version must be sent back on update. No server paths here. */
public final class ProfileViews {
    private ProfileViews() {}

    public record Input(Long id, Long version, String name, String kind, String format, String delimiter, boolean hasHeader,
                        String dateFormat, Map<String, String> columnMap) {
        public static Input of(InputProfile p) {
            InputProfileSpec s = InputProfileSpec.of(p);
            return new Input(p.getId(), p.getVersion(), s.name(), s.kind(), s.format(), s.delimiter(), s.hasHeader(), s.dateFormat(), s.columnMap());
        }
    }

    public record Output(Long id, Long version, String name, String format, String delimiter, boolean header, String dateFormat,
                         String encoding, boolean utf8Bom, String decimalSeparator, List<OutputProfileSpec.Column> columns) {
        public static Output of(OutputProfile p) {
            OutputProfileSpec s = OutputProfileSpec.of(p);
            return new Output(p.getId(), p.getVersion(), s.name(), s.format(), s.delimiter(), s.header(), s.dateFormat(), s.encoding(),
                    s.utf8Bom(), s.decimalSeparator(), s.columns());
        }
    }

    /** The profile file written by export and read by import. No database id, no version, no path. */
    public record InputFile(Integer schemaVersion, String type, String name, String kind, String format, String delimiter,
                            Boolean hasHeader, String dateFormat, Map<String, String> columnMap) {
        InputProfileSpec spec() {
            return new InputProfileSpec(name, kind, format, delimiter, hasHeader, dateFormat, columnMap);
        }
    }

    public record OutputFile(Integer schemaVersion, String type, String name, String format, String delimiter, Boolean header,
                             String dateFormat, String encoding, Boolean utf8Bom, String decimalSeparator,
                             List<OutputProfileSpec.Column> columns) {
        OutputProfileSpec spec() {
            return new OutputProfileSpec(name, format, delimiter, header, dateFormat, encoding, utf8Bom, decimalSeparator, columns);
        }
    }
}
