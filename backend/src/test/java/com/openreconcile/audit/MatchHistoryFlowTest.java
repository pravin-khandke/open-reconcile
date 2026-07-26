package com.openreconcile.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.matching.MatchCase;
import com.openreconcile.review.ReviewException;
import com.openreconcile.review.ReviewModels.LinkRequest;
import com.openreconcile.review.ReviewModels.UnmatchedRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MatchHistoryFlowTest extends AuditTestBase {

    private List<Map<String, Object>> rows() {
        return jdbc.queryForList("SELECT id, proposal_id, event, match_case, source, actor, total_payment, total_allocated,"
                + " currency FROM match_history ORDER BY id");
    }

    @Test
    void saving_a_proposal_writes_a_complete_snapshot() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        long proposal = proposeExact(payment, invoice, "100.0000");

        List<Map<String, Object>> rows = rows();
        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("event")).isEqualTo("PROPOSED");
        assertThat(((Number) row.get("proposal_id")).longValue()).isEqualTo(proposal);
        assertThat(row.get("source")).isEqualTo("MATCHING_JOB");
        assertThat(row.get("actor")).isEqualTo("system");
        assertThat(row.get("match_case")).isEqualTo("EXACT");
        assertThat((BigDecimal) row.get("total_payment")).isEqualByComparingTo("100.0000");
        assertThat((BigDecimal) row.get("total_allocated")).isEqualByComparingTo("100.0000");
        assertThat(row.get("currency")).isEqualTo("USD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_history_payment WHERE payment_id = ?", Integer.class, payment)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM match_history_invoice WHERE invoice_id = ?", Integer.class, invoice)).isEqualTo(1);

        HistoryPage page = historyService.list(payment, null, null, null, 0, 20);
        assertThat(page.totalElements()).isEqualTo(1);
        HistoryView view = page.content().get(0);
        assertThat(view.paymentIds()).containsExactly(payment);
        assertThat(view.invoiceIds()).containsExactly(invoice);
        HistoryDetail detail = historyService.get(view.id());
        assertThat(detail.payload().path("event").asText()).isEqualTo("PROPOSED");
        assertThat(detail.payload().path("payments").get(0).path("id").asLong()).isEqualTo(payment);
        assertThat(detail.payload().path("invoices").get(0).path("number").asText()).isEqualTo("INV-1");
        assertThat(detail.payload().path("invoices").get(0).path("customerName").asText()).isEqualTo("Acme Traders");
        assertThat(detail.payload().path("allocations").get(0).path("amount").asText()).isEqualTo("100.0000");
        assertThat(detail.payload().path("settings").path("dateWindowDays").asInt()).isEqualTo(30);
    }

    @Test
    void approval_appends_a_row_with_confirmed_allocations_and_flags() {
        long[] ids = cleanApprovedMatch();
        List<Map<String, Object>> rows = rows();
        assertThat(rows).extracting(r -> r.get("event")).containsExactly("PROPOSED", "APPROVED");
        Map<String, Object> approved = rows.get(1);
        assertThat(approved.get("actor")).isEqualTo("alice");
        assertThat(approved.get("source")).isEqualTo("REVIEWER");
        HistoryDetail detail = historyService.get(((Number) approved.get("id")).longValue());
        assertThat(detail.payload().path("payments").get(0).path("status").asText()).isEqualTo("APPROVED");
        assertThat(detail.payload().path("allocations").get(0).path("status").asText()).isEqualTo("CONFIRMED");
        assertThat(detail.payload().path("invoices").get(0).path("remaining").asText()).isEqualTo("0.0000");
        assertThat(detail.payload().path("extras").path("confirmedOverpayment").asBoolean()).isFalse();
        assertThat(detail.payload().path("extras").path("acknowledgedLowConfidence").asBoolean()).isFalse();
        assertThat(detail.payload().path("confirmedBy").asText()).isEqualTo("alice");
    }

    @Test
    void manual_link_and_unlink_are_recorded() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        long v = version(payment);
        review.link(payment, new LinkRequest(v, invoice, new BigDecimal("100.0000")), "rita");
        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("LINKED");
        HistoryDetail linked = historyService.get(((Number) rows().get(0).get("id")).longValue());
        assertThat(linked.payload().path("extras").path("action").asText()).isEqualTo("created");
        assertThat(linked.payload().path("allocations")).hasSize(1);

        long afterLink = version(payment);
        review.unlink(payment, invoice, afterLink, "rita");
        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("LINKED", "UNLINKED");
        HistoryDetail unlinked = historyService.get(((Number) rows().get(1).get("id")).longValue());
        assertThat(unlinked.payload().path("extras").path("amount").asText()).isEqualTo("100.0000");
        assertThat(unlinked.payload().path("extras").path("result").asText()).contains("NEW");
    }

    @Test
    void unmatched_of_a_proposed_payment_is_recorded_and_no_longer_active() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        proposeExact(payment, invoice, "100.0000");
        review.unmatched(payment, new UnmatchedRequest(version(payment), "not a customer payment"), "rita");

        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("PROPOSED", "UNMATCHED");
        HistoryDetail detail = historyService.get(((Number) rows().get(1).get("id")).longValue());
        assertThat(detail.payload().path("extras").path("reason").asText()).isEqualTo("not a customer payment");
        assertThat(detail.payload().path("allocations")).hasSize(1);

        AuditRunResult run = audit.run("alice", false);
        assertThat(run.run().recordsScanned()).isZero();
    }

    @Test
    void editing_a_payment_that_drops_its_proposal_records_expiry() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        proposeExact(payment, invoice, "100.0000");
        review.edit(payment, new com.openreconcile.review.ReviewModels.EditRequest(version(payment), null,
                "110.00", null, null, null, null, null, null, null), "rita");

        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("PROPOSED", "EXPIRED");
        HistoryDetail detail = historyService.get(((Number) rows().get(1).get("id")).longValue());
        assertThat(detail.payload().path("extras").path("reason").asText()).isEqualTo("payment edited");
        assertThat(detail.payload().path("payments").get(0).path("amount").asText()).isEqualTo("100.0000");
        assertThat(audit.run("alice", false).run().recordsScanned()).isZero();
    }

    @Test
    void a_stale_proposal_is_recorded_as_expired_before_it_is_removed() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        proposeExact(payment, invoice, "100.0000");
        jdbc.update("UPDATE invoice SET remaining = 40.0000 WHERE id = ?", invoice);

        assertThat(store.refreshStale()).isEqualTo(1);
        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("PROPOSED", "EXPIRED");
        assertThat(jdbc.queryForObject("SELECT proposal_id FROM match_history WHERE event = 'EXPIRED'", Long.class)).isNotNull();
    }

    @Test
    void reopen_is_an_active_history_event_again() {
        long[] ids = cleanApprovedMatch();
        long payment = ids[0];
        review.reopen(payment, version(payment), "rita");

        assertThat(rows()).extracting(r -> r.get("event")).containsExactly("PROPOSED", "APPROVED", "REOPENED");
        HistoryDetail reopened = historyService.get(((Number) rows().get(2).get("id")).longValue());
        assertThat(reopened.payload().path("payments").get(0).path("status").asText()).isEqualTo("PROPOSED");
        assertThat(reopened.payload().path("allocations").get(0).path("status").asText()).isEqualTo("PROPOSED");
        assertThat(reopened.payload().path("extras").path("previousStatus").asText()).isEqualTo("APPROVED");
        AuditRunResult run = audit.run("alice", false);
        assertThat(run.run().recordsScanned()).isEqualTo(1);
    }

    @Test
    void a_multi_payment_proposal_keeps_every_payment_in_its_snapshot() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long p1 = payment("60.0000", "USD", "Acme Traders");
        long p2 = payment("40.0000", "USD", "Acme Traders");
        tx.execute(s -> store.save(new com.openreconcile.matching.MatchProposal(List.of(p1, p2),
                List.of(new com.openreconcile.matching.MatchProposal.ProposedAllocation(p1, invoice, new BigDecimal("60.0000")),
                        new com.openreconcile.matching.MatchProposal.ProposedAllocation(p2, invoice, new BigDecimal("40.0000"))),
                MatchCase.MULTI_PAYMENT, BigDecimal.ZERO, 0.9, List.of("two payments"), false)));
        HistoryDetail detail = historyService.get(((Number) rows().get(0).get("id")).longValue());
        assertThat(detail.payload().path("payments")).hasSize(2);
        assertThat(detail.payload().path("allocations")).hasSize(2);
        HistoryPage page = historyService.list(null, invoice, null, "PROPOSED", 0, 20);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).paymentIds()).containsExactly(p1, p2);
    }

    @Test
    void unmatched_on_a_payment_without_a_proposal_is_recorded_too() {
        long payment = payment("100.0000", "USD", "Acme Traders");
        review.unmatched(payment, new UnmatchedRequest(version(payment), "salary credit"), "rita");
        List<Map<String, Object>> rows = rows();
        assertThat(rows).extracting(r -> r.get("event")).containsExactly("UNMATCHED");
        assertThat(rows.get(0).get("proposal_id")).isNull();
        HistoryDetail detail = historyService.get(((Number) rows.get(0).get("id")).longValue());
        assertThat(detail.payload().path("payments").get(0).path("status").asText()).isEqualTo("UNMATCHED");
        assertThat(audit.run("alice", false).run().recordsScanned()).isZero();
    }

    @Test
    void history_list_filters_pages_and_refuses_unknown_events() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        long proposal = proposeExact(payment, invoice, "100.0000");
        for (int i = 0; i < 4; i++) history.record(proposal, MatchEvent.LINKED, "rita", "REVIEWER", Map.of("step", i));

        HistoryPage first = historyService.list(null, null, proposal, "LINKED", 0, 2);
        assertThat(first.totalElements()).isEqualTo(4);
        assertThat(first.totalPages()).isEqualTo(2);
        assertThat(first.content()).hasSize(2);
        HistoryPage second = historyService.list(null, null, proposal, "LINKED", 1, 2);
        assertThat(second.content()).hasSize(2);
        assertThat(second.content().get(0).id()).isLessThan(first.content().get(0).id());
        assertThat(historyService.list(null, invoice, null, null, 0, 20).totalElements()).isEqualTo(5);
        assertThat(historyService.list(999999L, null, null, null, 0, 20).totalElements()).isZero();
        assertThatThrownBy(() -> historyService.list(null, null, null, "BOGUS", 0, 20))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(400));
        assertThatThrownBy(() -> historyService.get(999999L))
                .isInstanceOfSatisfying(AuditException.class, e -> assertThat(e.status().value()).isEqualTo(404));
    }

    @Test
    void a_reviewer_refusal_does_not_leave_a_history_row() {
        long customer = customer("Acme Traders");
        long invoice = invoice(customer, "INV-1", "100.0000", "USD");
        long payment = payment("100.0000", "USD", "Acme Traders");
        long v = version(payment);
        assertThatThrownBy(() -> review.link(payment, new LinkRequest(v, invoice, new BigDecimal("120.00")), "rita"))
                .isInstanceOf(ReviewException.class);
        assertThat(rows()).isEmpty();
    }
}
