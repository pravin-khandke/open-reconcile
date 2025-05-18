package com.openreconcile.export;

import com.openreconcile.profile.ColumnSpec;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.ProfileFormat;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Builders shared by the writer tests. */
final class Rows {
    private Rows() {}

    static ExportRow row(long paymentId, String payer, String applied) {
        return new ExportRow(paymentId, LocalDate.of(2025, 1, 5), "REF" + paymentId, payer, "C1", "Acme Ltd", "INV-" + paymentId,
                new BigDecimal(applied), new BigDecimal(applied), "INR", "EXACT", "EXPORTED");
    }

    static OutputProfile profile(ProfileFormat format, String... fieldsAndLabels) {
        List<ColumnSpec> cols = new ArrayList<>();
        for (int i = 0; i < fieldsAndLabels.length; i += 2) cols.add(new ColumnSpec(fieldsAndLabels[i], fieldsAndLabels[i + 1]));
        return new OutputProfile("Test " + format, format, ",", true, "yyyy-MM-dd", "UTF-8", cols);
    }

    static OutputProfile csv(String... fieldsAndLabels) {
        return profile(ProfileFormat.CSV, fieldsAndLabels);
    }
}
