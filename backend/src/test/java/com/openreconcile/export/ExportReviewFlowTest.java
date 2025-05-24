package com.openreconcile.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.review.ReviewException;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The approved state the review leaves behind is exactly what the export reads. */
class ExportReviewFlowTest extends ExportTestBase {
    @Autowired ReviewService review;
    @Autowired ProposalStore store;
    @Autowired TransactionTemplate tx;

    @Test
    void a_payment_approved_in_the_review_is_exported_once_and_then_cannot_be_reopened() throws Exception {
        long cust = customer("C", "Acme Ltd");
        long inv1 = invoice(cust, "INV-1", "60.00");
        long inv2 = invoice(cust, "INV-2", "40.00");
        jdbc.update("UPDATE invoice SET remaining = amount");
        long p = jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, payer, utr, status, return_entry, proposable)"
                + " VALUES ('STATEMENT', 100, 'INR', ?, 'Acme', 'UTR1', 'NEW', false, true) RETURNING id", Long.class, DAY);
        MatchProposal proposal = new MatchProposal(List.of(p), List.of(new ProposedAllocation(p, inv1, new BigDecimal("60.00")),
                new ProposedAllocation(p, inv2, new BigDecimal("40.00"))), MatchCase.SPLIT, BigDecimal.ZERO, 0.95, List.of("t"), false);
        tx.execute(s -> store.save(proposal));

        // nothing is exported before a person approves
        OutputProfile prof = csvProfile("PAYER", "Payer", "INVOICE_NO", "Inv", "APPLIED_AMOUNT", "Amt", "MATCH_CASE", "Case", "PAYMENT_REF", "Ref");
        assertThat(export.export(prof.getId(), "boss").isEmpty()).isTrue();

        review.approve(p, new ApproveRequest(version(p), null, null, null), "rev");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.rows()).isEqualTo(2);
        assertThat(read(r.file(), "UTF-8").split("\r\n")).containsExactly("Payer,Inv,Amt,Case,Ref",
                "Acme,INV-1,60.00,SPLIT,UTR1", "Acme,INV-2,40.00,SPLIT,UTR1");
        assertThat(statusOf(p)).isEqualTo("EXPORTED");

        assertThatThrownBy(() -> review.reopen(p, version(p), "rev")).isInstanceOfSatisfying(ReviewException.class,
                e -> assertThat(e.status()).isEqualTo(409));
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(export.export(prof.getId(), "boss").isEmpty()).isTrue();
        // the re-export still reproduces the same rows
        assertThat(read(export.reExport(prof.getId(), r.batchId(), "boss").file(), "UTF-8")).isEqualTo(read(r.file(), "UTF-8"));
    }
}
