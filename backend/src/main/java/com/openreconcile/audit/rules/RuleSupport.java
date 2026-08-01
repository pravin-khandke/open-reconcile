package com.openreconcile.audit.rules;

import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Small pure helpers shared by deterministic rules. */
public final class RuleSupport {
    private RuleSupport() {}

    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    public static BigDecimal sum(List<BigDecimal> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal v : values) total = total.add(nz(v));
        return total;
    }

    public static boolean differs(BigDecimal a, BigDecimal b, BigDecimal tolerance) {
        return nz(a).subtract(nz(b)).abs().compareTo(nz(tolerance)) > 0;
    }

    public static String money(BigDecimal v) {
        if (v == null) return "0";
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() < 2 ? s.setScale(2).toPlainString() : s.toPlainString();
    }

    public static Map<String, Object> evidence(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i] != null && pairs[i + 1] != null) out.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return out;
    }

    /** Normalizes a person or company name for similarity: lower case, punctuation to spaces, single spaces. */
    public static String normalizeName(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("\\s+", " ");
    }

    /** Allocations of one payment in this snapshot. */
    public static List<SnapshotAllocation> allocationsFor(MatchSnapshot m, long paymentId) {
        return m.allocations().stream().filter(a -> a.paymentId() == paymentId).toList();
    }

    /** Total allocated amount per invoice id within this snapshot. */
    public static Map<Long, BigDecimal> allocatedPerInvoice(MatchSnapshot m) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (SnapshotAllocation a : m.allocations()) {
            out.merge(a.invoiceId(), nz(a.amount()), BigDecimal::add);
        }
        return out;
    }

    public static SnapshotPayment payment(MatchSnapshot m, long paymentId) {
        return m.payment(paymentId).orElse(null);
    }

    public static SnapshotInvoice invoice(MatchSnapshot m, long invoiceId) {
        return m.invoice(invoiceId).orElse(null);
    }
}
