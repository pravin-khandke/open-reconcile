package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.matching.MatchCase;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ReviewVersionTest extends ReviewTestBase {
    private long[] proposed() {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.EXACT, "0");
        return new long[] {p, inv};
    }

    @Test
    void every_change_needs_a_version() {
        long[] ids = proposed();
        long p = ids[0];
        long inv2 = invoice(customer("B"), "INV-2", "10.00", "INR");
        assertThat(refused(() -> review.approve(p, new ReviewModels.ApproveRequest(null, null, null, null), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.approve(p, null, "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.link(p, new ReviewModels.LinkRequest(null, inv2, BigDecimal.ONE), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.unlink(p, ids[1], null, "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.unmatched(p, new ReviewModels.UnmatchedRequest(null, null), "rev")).status()).isEqualTo(400);
        assertThat(refused(() -> review.reopen(p, null, "rev")).status()).isEqualTo(400);
        assertThat(statusOf(p)).isEqualTo("PROPOSED");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action LIKE 'REVIEW_%'")).isZero();
    }

    @Test
    void a_stale_version_conflicts_and_changes_nothing() {
        long[] ids = proposed();
        long p = ids[0];
        long stale = version(p);
        review.edit(p, new ReviewModels.EditRequest(stale, null, null, null, null, null, null, null, "a note", null), "other");
        long inv2 = invoice(customer("B"), "INV-2", "10.00", "INR");

        assertThat(refused(() -> review.approve(p, new ReviewModels.ApproveRequest(stale, null, null, null), "rev")).code()).isEqualTo("VERSION_CONFLICT");
        assertThat(refused(() -> review.link(p, new ReviewModels.LinkRequest(stale, inv2, BigDecimal.ONE), "rev")).status()).isEqualTo(409);
        assertThat(refused(() -> review.unlink(p, ids[1], stale, "rev")).status()).isEqualTo(409);
        assertThat(refused(() -> review.unmatched(p, new ReviewModels.UnmatchedRequest(stale, null), "rev")).status()).isEqualTo(409);
        assertThat(statusOf(p)).isEqualTo("PROPOSED");
        assertThat(remaining(ids[1])).isEqualByComparingTo("100.00");
        assertThat(count("SELECT count(*) FROM allocation WHERE status = 'CONFIRMED'")).isZero();
        assertThat(count("SELECT count(*) FROM allocation")).isEqualTo(1);

        review.approve(p, new ReviewModels.ApproveRequest(version(p), null, null, null), "rev");
        long v = version(p);
        assertThat(refused(() -> review.reopen(p, v - 1, "rev")).status()).isEqualTo(409);
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        review.reopen(p, v, "rev");
        assertThat(statusOf(p)).isEqualTo("PROPOSED");
    }
}
