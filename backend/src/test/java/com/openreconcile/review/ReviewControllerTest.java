package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.matching.MatchCase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class ReviewControllerTest extends ReviewTestBase {
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;

    private MockHttpSession admin;
    private MockHttpSession reviewer;

    @BeforeEach
    void logins() throws Exception {
        userRepo.deleteAll();
        users.create("boss", "pw-boss", Role.ADMIN);
        users.create("rev", "pw-rev", Role.REVIEWER);
        admin = login("boss", "pw-boss");
        reviewer = login("rev", "pw-rev");
    }

    private MockHttpSession login(String user, String pass) throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}")).andExpect(status().isOk());
        return s;
    }

    private static MockHttpServletRequestBuilder ajax(MockHttpServletRequestBuilder b, MockHttpSession s, String body) {
        b.session(s).header("X-Requested-With", "XMLHttpRequest");
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return b;
    }

    @Test
    void every_endpoint_needs_a_login() throws Exception {
        long p = payment("10.00", "INR", "x");
        mvc.perform(get("/api/review/queue")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/review/payments/" + p)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/review/payments/" + p + "/approve").header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        assertThat(statusOf(p)).isEqualTo("NEW");
    }

    @Test
    void mutating_calls_need_the_ajax_header() throws Exception {
        long p = payment("10.00", "INR", "x");
        mvc.perform(post("/api/review/payments/" + p + "/unmatched").session(reviewer)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/review/payments/" + p).session(reviewer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"payer\":\"z\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/review/payments/" + p + "/approve").session(reviewer)).andExpect(status().isForbidden());
        mvc.perform(post("/api/review/payments/" + p + "/reopen").session(reviewer)).andExpect(status().isForbidden());
        mvc.perform(post("/api/review/payments/" + p + "/links").session(reviewer)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/review/payments/" + p + "/links/1").session(reviewer)).andExpect(status().isForbidden());
        assertThat(statusOf(p)).isEqualTo("NEW");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action LIKE 'REVIEW_%'")).isZero();
        // with the header both roles are accepted
        mvc.perform(ajax(post("/api/review/payments/" + p + "/unmatched"), admin, "{\"version\":" + version(p) + "}")).andExpect(status().isOk());
    }

    @Test
    void the_queue_is_paged_filtered_and_sorted() throws Exception {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p1 = payment("100.00", "INR", "Acme");
        long p2 = payment("50.00", "INR", "Beta");
        propose(p1, inv, "100.00", MatchCase.EXACT, "0");
        jdbc.update("UPDATE payment SET date = date + 1 WHERE id = ?", p1);

        mvc.perform(get("/api/review/queue").session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(p2))
                .andExpect(jsonPath("$.content[1].id").value(p1))
                .andExpect(jsonPath("$.content[1].matchCase").value("EXACT"))
                .andExpect(jsonPath("$.content[1].confidence").isNumber())
                .andExpect(jsonPath("$.content[1].lowConfidenceCount").value(0))
                .andExpect(jsonPath("$.content[0].needsManualEntry").value(false));
        mvc.perform(get("/api/review/queue?status=PROPOSED").session(admin))
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.content[0].id").value(p1))
                .andExpect(jsonPath("$.content[0].payer").value("Acme"));
        mvc.perform(get("/api/review/queue?status=NEW&size=1&page=0").session(admin))
                .andExpect(jsonPath("$.content.length()").value(1));
    }

    @Test
    void the_page_size_is_capped_and_odd_paging_is_safe() throws Exception {
        mvc.perform(get("/api/review/queue?size=100000").session(reviewer)).andExpect(jsonPath("$.size").value(200));
        mvc.perform(get("/api/review/queue?size=0&page=-4").session(reviewer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(1)).andExpect(jsonPath("$.page").value(0));
        mvc.perform(get("/api/review/queue?status=BOGUS").session(reviewer)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/review/queue?size=abc").session(reviewer)).andExpect(status().isBadRequest());
    }

    @Test
    void the_queue_counts_low_confidence_flags() throws Exception {
        long p = payment("10.00", "INR", "x");
        jdbc.update("UPDATE payment SET ocr_confidence = '{\"low\":[\"amount\",\"date\"]}'::jsonb WHERE id = ?", p);
        mvc.perform(get("/api/review/queue").session(reviewer)).andExpect(jsonPath("$.content[0].lowConfidenceCount").value(2));
    }

    @Test
    void the_detail_shows_the_proposal_the_flags_and_no_image_for_a_statement_row() throws Exception {
        long c = customer("Acme Traders");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("120.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.OVERPAYMENT, "20.00");
        jdbc.update("UPDATE payment SET ocr_confidence = '{\"confidence\":{\"payer\":0.4},\"low\":[\"payer\"]}'::jsonb WHERE id = ?", p);
        mvc.perform(get("/api/review/payments/" + p).session(reviewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").doesNotExist())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.version").isNumber())
                .andExpect(jsonPath("$.lowConfidenceFields[0]").value("payer"))
                .andExpect(jsonPath("$.proposal.matchCase").value("OVERPAYMENT"))
                .andExpect(jsonPath("$.proposal.contested").value(false))
                .andExpect(jsonPath("$.proposal.allocations[0].invoiceNumber").value("INV-1"))
                .andExpect(jsonPath("$.proposal.allocations[0].customerName").value("Acme Traders"))
                .andExpect(jsonPath("$.proposal.allocations[0].invoiceRemaining").value(100.0))
                .andExpect(jsonPath("$.proposal.allocations[0].amount").value(100.0))
                .andExpect(jsonPath("$.proposal.difference").value(20.0))
                .andExpect(jsonPath("$.warnings[0]").isString());
        mvc.perform(get("/api/review/payments/987654").session(reviewer)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").isString());
    }

    @Test
    void errors_are_json_with_the_right_status_and_no_stack_trace() throws Exception {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("120.00", "INR", "Acme");
        propose(p, inv, "100.00", MatchCase.OVERPAYMENT, "20.00");
        mvc.perform(ajax(post("/api/review/payments/" + p + "/approve"), reviewer, "{\"version\":" + version(p) + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").isString())
                .andExpect(jsonPath("$.code").value("UNCONFIRMED_DIFFERENCE"))
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("at com."))));
        mvc.perform(ajax(put("/api/review/payments/" + p), reviewer, "{\"version\":0,\"amount\":\"-1\"}")).andExpect(status().isBadRequest());
        mvc.perform(ajax(put("/api/review/payments/" + p), reviewer, "{not json")).andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("Exception"))));
        mvc.perform(ajax(put("/api/review/payments/" + p), reviewer, "{\"version\":0,\"unknownField\":1}")).andExpect(status().isBadRequest());
        mvc.perform(ajax(put("/api/review/payments/abc"), reviewer, "{\"version\":0}")).andExpect(status().isBadRequest());
        mvc.perform(ajax(post("/api/review/payments/987654/approve"), reviewer, "{\"version\":0}")).andExpect(status().isNotFound());
        mvc.perform(ajax(post("/api/review/payments/" + p + "/approve"), reviewer, "{}")).andExpect(status().isBadRequest());
        mvc.perform(ajax(post("/api/review/payments/" + p + "/reopen"), reviewer, "{\"version\":" + version(p) + "}")).andExpect(status().isConflict());
        mvc.perform(ajax(post("/api/review/payments/" + p + "/reopen"), reviewer, null)).andExpect(status().isBadRequest());
    }

    @Test
    void a_huge_request_body_is_refused() throws Exception {
        long p = payment("10.00", "INR", "x");
        String big = "{\"version\":0,\"narration\":\"" + "a".repeat(200_000) + "\"}";
        mvc.perform(ajax(put("/api/review/payments/" + p), reviewer, big)).andExpect(status().isPayloadTooLarge());
        assertThat(version(p)).isZero();
    }

    @Test
    void a_full_review_through_http() throws Exception {
        long c = customer("Acme");
        long inv = invoice(c, "INV-1", "100.00", "INR");
        long p = payment("100.00", "INR", "Acme");
        mvc.perform(ajax(post("/api/review/payments/" + p + "/links"), reviewer, "{\"version\":" + version(p) + ",\"invoiceId\":" + inv + ",\"amount\":100.00}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.proposal.matchCase").value("EXACT"));
        mvc.perform(ajax(post("/api/review/payments/" + p + "/approve"), reviewer, "{\"version\":" + version(p) + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedBy").value("rev"));
        mvc.perform(ajax(post("/api/review/payments/" + p + "/reopen"), admin, "{\"version\":" + version(p) + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PROPOSED"));
        mvc.perform(ajax(delete("/api/review/payments/" + p + "/links/" + inv + "?version=" + version(p)), admin, null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NEW"));
        mvc.perform(ajax(put("/api/review/payments/" + p), admin, "{\"version\":" + version(p) + ",\"payer\":\"Acme Ltd\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.payer").value("Acme Ltd"));
        mvc.perform(ajax(put("/api/review/payments/" + p), admin, "{\"version\":0,\"payer\":\"Stale\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }
}
