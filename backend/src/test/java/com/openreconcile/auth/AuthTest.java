package com.openreconcile.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.AbstractPostgresTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class AuthTest extends AbstractPostgresTest {

    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository repo;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        repo.deleteAll();
    }

    private ResultActions login(String user, String pass, MockHttpSession session) throws Exception {
        return mvc.perform(post("/api/login")
                .session(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}"));
    }

    @Test
    void bootstrap_creates_admin_from_env_when_empty() {
        new BootstrapAdmin(users, "root", "s3cret-pass-long").run(null);
        User u = repo.findByUsername("root").orElseThrow();
        assertThat(u.getRole()).isEqualTo(Role.ADMIN);
        assertThat(u.isEnabled()).isTrue();
    }

    @Test
    void bootstrap_does_nothing_when_users_exist() {
        users.create("alice", "pw-alice", Role.REVIEWER);
        new BootstrapAdmin(users, "root", "s3cret-pass-long").run(null);
        assertThat(repo.count()).isEqualTo(1);
        assertThat(repo.findByUsername("root")).isEmpty();
    }

    @Test
    void bootstrap_does_nothing_when_env_missing() {
        new BootstrapAdmin(users, "", "").run(null);
        new BootstrapAdmin(users, "root", null).run(null);
        assertThat(repo.count()).isZero();
    }

    @Test
    void reviewer_gets_403_on_admin_api() throws Exception {
        users.create("rev", "pw-rev", Role.REVIEWER);
        MockHttpSession session = new MockHttpSession();
        login("rev", "pw-rev", session).andExpect(status().isOk());
        mvc.perform(get("/api/admin/ping").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("rev"))
                .andExpect(jsonPath("$.role").value("REVIEWER"));
    }

    @Test
    void admin_can_reach_admin_api() throws Exception {
        users.create("boss", "pw-boss", Role.ADMIN);
        MockHttpSession session = new MockHttpSession();
        login("boss", "pw-boss", session).andExpect(status().isOk());
        mvc.perform(get("/api/admin/ping").session(session)).andExpect(status().isOk());
    }

    @Test
    void anonymous_gets_401() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/ping")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    void password_is_not_stored_in_plain_text() {
        users.create("carol", "plain-secret", Role.REVIEWER);
        String stored = jdbc.queryForObject(
                "SELECT password_hash FROM app_user WHERE username = 'carol'", String.class);
        assertThat(stored).isNotEqualTo("plain-secret").startsWith("$2");
    }

    @Test
    void disabled_user_cannot_log_in() throws Exception {
        User u = users.create("dave", "pw-dave", Role.REVIEWER);
        u.setEnabled(false);
        repo.save(u);
        login("dave", "pw-dave", new MockHttpSession()).andExpect(status().isUnauthorized());
    }

    @Test
    void login_with_wrong_password_is_rejected() throws Exception {
        users.create("erin", "pw-erin", Role.REVIEWER);
        login("erin", "wrong", new MockHttpSession()).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_ends_the_session() throws Exception {
        users.create("fay", "pw-fay", Role.REVIEWER);
        MockHttpSession session = new MockHttpSession();
        login("fay", "pw-fay", session).andExpect(status().isOk());
        mvc.perform(post("/api/logout").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/me").session(session)).andExpect(status().isUnauthorized());
    }
}
