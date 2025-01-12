package com.openreconcile.matching;

import com.openreconcile.domain.Invoice;
import com.openreconcile.domain.Payment;
import com.openreconcile.domain.PaymentSource;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Invoices and payments that are never saved, with ids assigned by hand. */
final class TestInvoices {
    static final LocalDate DAY = LocalDate.of(2024, 12, 1);
    private static long nextId = 1000;

    private TestInvoices() {}

    static Invoice invoice(String remaining) {
        return invoice(1L, remaining);
    }

    static Invoice invoice(long customerId, String remaining) {
        Invoice i = new Invoice(customerId, "INV-" + nextId, new BigDecimal(remaining), "INR", DAY, DAY);
        setId(Invoice.class, i, nextId++);
        return i;
    }

    static List<Invoice> invoices(String... remaining) {
        List<Invoice> out = new ArrayList<>();
        for (String r : remaining) out.add(invoice(r));
        return out;
    }

    static Payment payment(String amount) {
        Payment p = new Payment(PaymentSource.STATEMENT, new BigDecimal(amount), "INR", DAY);
        setId(Payment.class, p, nextId++);
        return p;
    }

    private static void setId(Class<?> type, Object target, long id) {
        try {
            Field f = type.getDeclaredField("id");
            f.setAccessible(true);
            f.set(target, id);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
