package com.openreconcile.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Empties users, profiles and the admin audit rows, and offers real login sessions and request helpers. */
@SpringBootTest
@AutoConfigureMockMvc
abstract class AdminTestBase extends AbstractPostgresTest {
    static final String PW = "a-long-test-password";

    @Autowired protected MockMvc mvc;
    @Autowired protected UserService users;
    @Autowired protected JdbcTemplate jdbc;
    protected final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void emptyAdminTables() {
        jdbc.update("DELETE FROM audit_log");
        jdbc.update("DELETE FROM app_user");
        jdbc.update("UPDATE import_file SET input_profile_id = NULL");
        jdbc.update("DELETE FROM export_batch_payment");
        jdbc.update("DELETE FROM export_batch");
        jdbc.update("DELETE FROM input_profile");
        jdbc.update("DELETE FROM output_profile WHERE name <> 'Default CSV'");
        jdbc.update("DELETE FROM plugin_state");
    }

    /** Creates the user directly (the service has no password policy) and logs in with a real session. */
    protected MockHttpSession login(String username, Role role) throws Exception {
        if (jdbc.queryForObject("SELECT count(*) FROM app_user WHERE username = ?", Integer.class, username) == 0) {
            users.create(username, PW, role);
        }
        return loginWith(username, PW);
    }

    protected MockHttpSession loginWith(String username, String password) throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("username", username, "password", password))))
                .andExpect(status().isOk());
        return s;
    }

    protected MockHttpServletRequestBuilder req(HttpMethod m, String url, MockHttpSession s, Object body) throws Exception {
        MockHttpServletRequestBuilder b = switch (m.name()) {
            case "GET" -> get(url);
            case "POST" -> post(url);
            case "PUT" -> put(url);
            case "DELETE" -> delete(url);
            default -> throw new IllegalArgumentException(m.name());
        };
        if (s != null) b.session(s);
        b.header("X-Requested-With", "XMLHttpRequest");
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body instanceof String str ? str : json.writeValueAsString(body));
        return b;
    }

    protected MvcResult call(HttpMethod m, String url, MockHttpSession s, Object body) throws Exception {
        return mvc.perform(req(m, url, s, body)).andReturn();
    }

    protected JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    protected long userId(String username) {
        return jdbc.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, username);
    }

    protected List<String> auditDetails(String action) {
        return jdbc.queryForList("SELECT coalesce(detail, '') FROM audit_log WHERE action = ? ORDER BY id", String.class, action);
    }
}
