package com.openreconcile.ingest;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ImportProfilesEndpointTest extends IngestTestBase {
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;
    @Autowired InputProfileService profiles;

    private MockHttpSession login(String user, String pass) throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}")).andExpect(status().isOk());
        return s;
    }

    @BeforeEach
    void seed() {
        userRepo.deleteAll();
        users.create("boss", "pw-boss", Role.ADMIN);
        users.create("rev", "pw-rev", Role.REVIEWER);
    }

    @Test
    void both_roles_read_id_name_and_format_only_and_anonymous_is_refused() throws Exception {
        profiles.create(new InputProfile("Zeta bank", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ";", true, "dd/MM/yyyy",
                Map.of(CanonicalField.AMOUNT, "Secret column", CanonicalField.DATE, "Dt")));
        profiles.create(new InputProfile("Alpha bank", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(CanonicalField.AMOUNT, "Amt", CanonicalField.DATE, "Dt")));
        mvc.perform(get("/api/imports/profiles")).andExpect(status().isUnauthorized());
        for (String[] who : new String[][] {{"boss", "pw-boss"}, {"rev", "pw-rev"}}) {
            mvc.perform(get("/api/imports/profiles").session(login(who[0], who[1]))).andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)))
                    .andExpect(jsonPath("$[0].name").value("Alpha bank")).andExpect(jsonPath("$[0].format").value("XLSX"))
                    .andExpect(jsonPath("$[0].id").isNumber())
                    .andExpect(jsonPath("$[1].name").value("Zeta bank"))
                    .andExpect(jsonPath("$[0].columnMap").doesNotExist()).andExpect(jsonPath("$[0].delimiter").doesNotExist())
                    .andExpect(jsonPath("$[0].dateFormat").doesNotExist()).andExpect(jsonPath("$[0].kind").doesNotExist())
                    .andExpect(content().string(not(containsString("Secret column"))));
        }
    }
}
