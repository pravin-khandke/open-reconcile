package com.openreconcile.export;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.ProfileFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/** The read only lists the export screen needs. Readable by ADMIN and REVIEWER, no AJAX header on a GET. */
@AutoConfigureMockMvc
class ExportReadEndpointsTest extends ExportTestBase {
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;

    private MockHttpSession admin;
    private MockHttpSession reviewer;

    @BeforeEach
    void logins() throws Exception {
        jdbc.update("DELETE FROM output_profile");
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

    @Test
    void all_three_need_a_login_and_both_roles_may_read() throws Exception {
        for (String path : new String[] {"/api/export/profiles", "/api/export/batches", "/api/export/ready"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).session(reviewer)).andExpect(status().isOk());
            mvc.perform(get(path).session(admin)).andExpect(status().isOk());
        }
    }

    @Test
    void profiles_list_only_id_name_and_format() throws Exception {
        OutputProfile b = profile(ProfileFormat.XLSX, "bravo", "PAYER", "Who");
        OutputProfile a = csvProfile("PAYER", "Secret label");
        mvc.perform(get("/api/export/profiles").session(reviewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").isNumber()).andExpect(jsonPath("$[0].name").isString())
                .andExpect(jsonPath("$[0].format").isString())
                .andExpect(jsonPath("$[0].columns").doesNotExist()).andExpect(jsonPath("$[0].delimiter").doesNotExist())
                .andExpect(jsonPath("$[0].encoding").doesNotExist()).andExpect(jsonPath("$[0].dateFormat").doesNotExist())
                .andExpect(jsonPath("$[0].version").doesNotExist())
                .andExpect(content().string(not(containsString("Secret label"))))
                .andExpect(content().string(not(containsString("UTF-8"))))
                .andExpect(content().string(containsString(a.getName())))
                .andExpect(content().string(containsString(b.getName())));
    }

    @Test
    void batches_are_newest_first_with_names_only_and_the_page_size_is_capped() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        ExportResult first = export.export(prof.getId(), "rev");
        approved("B", "2.00");
        ExportResult second = export.export(prof.getId(), "boss");
        ExportResult again = export.reExport(null, first.batchId(), false, "boss");

        mvc.perform(get("/api/export/batches").session(reviewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(3)))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].id").value(again.batchId()))
                .andExpect(jsonPath("$.content[0].reExport").value(true))
                .andExpect(jsonPath("$.content[0].sourceBatchId").value(first.batchId()))
                .andExpect(jsonPath("$.content[1].id").value(second.batchId()))
                .andExpect(jsonPath("$.content[1].reExport").value(false))
                .andExpect(jsonPath("$.content[1].sourceBatchId").doesNotExist())
                .andExpect(jsonPath("$.content[1].createdBy").value("boss"))
                .andExpect(jsonPath("$.content[1].profileName").value(prof.getName()))
                .andExpect(jsonPath("$.content[1].fileName").value(second.fileName()))
                .andExpect(jsonPath("$.content[1].rows").value(1))
                .andExpect(jsonPath("$.content[1].payments").value(1))
                .andExpect(jsonPath("$.content[1].published").value(true))
                .andExpect(jsonPath("$.content[1].createdAt").isString())
                .andExpect(jsonPath("$.content[2].id").value(first.batchId()))
                .andExpect(content().string(not(containsString(out.toString()))))
                .andExpect(content().string(not(containsString("temp"))));

        mvc.perform(get("/api/export/batches?size=1&page=1").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1))).andExpect(jsonPath("$.content[0].id").value(second.batchId()))
                .andExpect(jsonPath("$.totalPages").value(3));
        mvc.perform(get("/api/export/batches?size=100000&page=-4").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(lessThanOrEqualTo(100))).andExpect(jsonPath("$.page").value(0));
        mvc.perform(get("/api/export/batches?size=abc").session(admin)).andExpect(status().isBadRequest());
    }

    @Test
    void ready_counts_approved_payments_and_their_confirmed_allocations_only() throws Exception {
        mvc.perform(get("/api/export/ready").session(reviewer)).andExpect(jsonPath("$.approvedPayments").value(0))
                .andExpect(jsonPath("$.approvedAllocations").value(0));
        approved(DAY, "A", "10.00", "4.00", "6.00");
        approved(DAY, "B", "5.00");
        long proposed = payment("PROPOSED", DAY, "C", "9.00");
        allocate(proposed, invoice(customer("C", "C"), "INV-X", "9.00"), "9.00", "PROPOSED");
        mvc.perform(get("/api/export/ready").session(reviewer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedPayments").value(2)).andExpect(jsonPath("$.approvedAllocations").value(3));
        export.export(csvProfile("PAYER", "P").getId(), "rev");
        mvc.perform(get("/api/export/ready").session(admin)).andExpect(jsonPath("$.approvedPayments").value(0))
                .andExpect(jsonPath("$.approvedAllocations").value(0));
    }
}
