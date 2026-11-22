package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.matching.MatchCase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MatchAuditServiceTest extends AuditTestBase {

    private void seedAnomaly() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "INR", "Wrong Person");
        propose(payment, invoice, "100.0000", MatchCase.EXACT, "0", 0.50);
    }
}
