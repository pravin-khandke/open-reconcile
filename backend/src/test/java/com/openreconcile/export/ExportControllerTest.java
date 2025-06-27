package com.openreconcile.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.profile.OutputProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@AutoConfigureMockMvc
class ExportControllerTest extends ExportTestBase {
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

    private static MockHttpServletRequestBuilder exportCall(MockHttpSession s, String body) {
        return post("/api/export").session(s).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void it_needs_a_login() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        mvc.perform(post("/api/export").header("X-Requested-With", "XMLHttpRequest").contentType(MediaType.APPLICATION_JSON)
                .content("{\"outputProfileId\":" + prof.getId() + "}")).andExpect(status().isUnauthorized());
        assertThat(statusOf(p)).isEqualTo("APPROVED");
    }

    @Test
    void it_needs_the_ajax_header() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        mvc.perform(post("/api/export").session(reviewer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"outputProfileId\":" + prof.getId() + "}")).andExpect(status().isForbidden());
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(files()).isEmpty();
    }

    @Test
    void admin_and_reviewer_can_export_and_the_response_names_the_file_but_not_the_path() throws Exception {
        approved("A", "1.00");
        long q = approved("B", "2.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        String body = "{\"outputProfileId\":" + prof.getId() + "}";
        mvc.perform(exportCall(reviewer, body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.rows").value(2)).andExpect(jsonPath("$.payments").value(2))
                .andExpect(jsonPath("$.batchId").isNumber())
                .andExpect(jsonPath("$.fileName").value(org.hamcrest.Matchers.matchesPattern("csv-\\d+_\\d{8}-\\d{6}_\\d+\\.csv")))
                .andExpect(content().string(not(containsString(out.toString()))))
                .andExpect(content().string(not(containsString("/"))))
                .andExpect(jsonPath("$.file").doesNotExist());
        assertThat(statusOf(q)).isEqualTo("EXPORTED");
        assertThat(files()).hasSize(1);
        // nothing left: a clear message, no batch
        mvc.perform(exportCall(admin, body)).andExpect(status().isOk()).andExpect(jsonPath("$.batchId").doesNotExist())
                .andExpect(jsonPath("$.rows").value(0)).andExpect(jsonPath("$.message").value(containsString("no approved payments")));
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
    }

    @Test
    void errors_are_json_without_paths() throws Exception {
        approved("A", "1.00");
        mvc.perform(exportCall(admin, "{\"outputProfileId\":99999}")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(exportCall(admin, "{}")).andExpect(status().isBadRequest());
        mvc.perform(exportCall(admin, "{\"outputProfileId\":1,\"extra\":true}")).andExpect(status().isBadRequest());
        mvc.perform(exportCall(admin, "{\"outputProfileId\":\"abc\"}")).andExpect(status().isBadRequest());
        mvc.perform(exportCall(admin, "not json")).andExpect(status().isBadRequest());
        // an outbound folder that cannot be used: 500 with a generic message
        java.nio.file.Path file = java.nio.file.Files.createFile(out.resolve("afile"));
        setOutbound(file.resolve("sub").toString());
        OutputProfile prof = csvProfile("PAYER", "P");
        mvc.perform(exportCall(admin, "{\"outputProfileId\":" + prof.getId() + "}")).andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString(out.toString())))).andExpect(jsonPath("$.code").value("OUTBOUND_UNAVAILABLE"));
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'APPROVED'")).isEqualTo(1);
    }

    @Test
    void re_export_needs_a_login_and_the_ajax_header_and_a_known_batch() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = export.export(prof.getId(), "boss").batchId();
        String url = "/api/export/batches/" + batch + "/re-export";
        mvc.perform(post(url).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isUnauthorized());
        mvc.perform(post(url).session(reviewer)).andExpect(status().isForbidden());
        mvc.perform(post("/api/export/batches/987654/re-export").session(reviewer).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
    }

    @Test
    void re_export_returns_the_new_batch_summary_without_a_server_path() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = export.export(prof.getId(), "boss").batchId();
        mvc.perform(post("/api/export/batches/" + batch + "/re-export").session(reviewer).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows").value(1)).andExpect(jsonPath("$.payments").value(1))
                .andExpect(jsonPath("$.batchId").value(org.hamcrest.Matchers.not(batch)))
                .andExpect(jsonPath("$.fileName").value(org.hamcrest.Matchers.endsWith(".csv")))
                .andExpect(content().string(not(containsString(out.toString())))).andExpect(content().string(not(containsString("/"))));
        mvc.perform(post("/api/export/batches/" + batch + "/re-export").session(admin).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content("{\"outputProfileId\":" + prof.getId() + "}")).andExpect(status().isOk());
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(files()).hasSize(3);
    }

    @Test
    void regenerating_an_unpublished_batch_with_both_files_missing_needs_force() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        ExportResult r = export.export(prof.getId(), "boss");
        jdbc.update("UPDATE export_batch SET published = FALSE, temp_file_name = NULL WHERE id = ?", r.batchId());
        java.nio.file.Files.delete(r.file());
        String url = "/api/export/batches/" + r.batchId() + "/re-export";
        mvc.perform(post(url).session(admin).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FILE_MAYBE_DELIVERED")).andExpect(content().string(not(containsString(out.toString()))));
        assertThat(files()).isEmpty();
        mvc.perform(post(url).session(admin).header("X-Requested-With", "XMLHttpRequest").contentType(MediaType.APPLICATION_JSON)
                .content("{\"force\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.batchId").value(r.batchId()))
                .andExpect(jsonPath("$.fileName").value(r.fileName()));
        assertThat(files()).hasSize(1);
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
    }
}
