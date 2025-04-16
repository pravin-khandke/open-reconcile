package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import com.openreconcile.auth.Role;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

class UserAdminTest extends AdminTestBase {

    private int post(MockHttpSession s, String url, Object body) throws Exception {
        return call(POST, url, s, body).getResponse().getStatus();
    }

    private MvcResult create(MockHttpSession s, String username, String password, String role) throws Exception {
        return call(POST, "/api/admin/users", s, Map.of("username", username, "password", password, "role", role));
    }

    @Test
    void admin_creates_disables_and_resets_user() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MvcResult created = create(admin, "  Alice.Smith ", "correct horse battery", "REVIEWER");
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        assertThat(body(created).get("username").asText()).isEqualTo("alice.smith");
        long id = body(created).get("id").asLong();
        assertThat(created.getResponse().getContentAsString()).doesNotContain("password").doesNotContain("$2");

        loginWith("alice.smith", "correct horse battery");
        assertThat(call(POST, "/api/admin/users/" + id + "/disable", admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT enabled FROM app_user WHERE id = ?", Boolean.class, id)).isFalse();
        assertThat(call(POST, "/api/login", null, Map.of("username", "alice.smith", "password", "correct horse battery"))
                .getResponse().getStatus()).isEqualTo(401);

        assertThat(call(POST, "/api/admin/users/" + id + "/enable", admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(PUT, "/api/admin/users/" + id + "/password", admin, Map.of("password", "a brand new passphrase"))
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(call(POST, "/api/login", null, Map.of("username", "alice.smith", "password", "correct horse battery"))
                .getResponse().getStatus()).isEqualTo(401);
        loginWith("alice.smith", "a brand new passphrase");

        MvcResult list = call(GET, "/api/admin/users", admin, null);
        assertThat(list.getResponse().getStatus()).isEqualTo(200);
        assertThat(list.getResponse().getContentAsString()).doesNotContain("password").doesNotContain("$2").contains("alice.smith");
        MvcResult one = call(GET, "/api/admin/users/" + id, admin, null);
        assertThat(body(one).get("role").asText()).isEqualTo("REVIEWER");
        assertThat(one.getResponse().getContentAsString()).doesNotContain("$2");
        assertThat(call(GET, "/api/admin/users/999999", admin, null).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void update_changes_role_enabled_and_display_name() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        long id = body(create(admin, "bob", "correct horse battery", "REVIEWER")).get("id").asLong();
        MvcResult r = call(PUT, "/api/admin/users/" + id, admin, Map.of("role", "ADMIN", "enabled", true, "displayName", "Bob B"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(r).get("role").asText()).isEqualTo("ADMIN");
        assertThat(body(r).get("displayName").asText()).isEqualTo("Bob B");
        assertThat(call(PUT, "/api/admin/users/" + id, admin, Map.of("role", "SUPERUSER", "enabled", true)).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(PUT, "/api/admin/users/" + id, admin, "{\"role\":\"ADMIN\",\"enabled\":true,\"extra\":1}").getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void usernames_are_normalized_unique_ignoring_case_and_validated() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        assertThat(create(admin, "Carol", "correct horse battery", "REVIEWER").getResponse().getStatus()).isEqualTo(201);
        assertThat(create(admin, "CAROL", "correct horse battery", "REVIEWER").getResponse().getStatus()).isEqualTo(409);
        assertThat(create(admin, " carol ", "correct horse battery", "REVIEWER").getResponse().getStatus()).isEqualTo(409);
        for (String bad : List.of("ab", "a".repeat(65), "has space", "semi;colon", "slash/name", "ünïcode", "", "   ", "x<y")) {
            MvcResult r = create(admin, bad, "correct horse battery", "REVIEWER");
            assertThat(r.getResponse().getStatus()).as(bad).isEqualTo(400);
            assertThat(body(r).get("errors").has("username")).as(bad).isTrue();
        }
        assertThat(create(admin, "a.b_c-9", "correct horse battery", "REVIEWER").getResponse().getStatus()).isEqualTo(201);
        // login is case-insensitive too
        loginWith("CAROL", "correct horse battery");
    }

    @Test
    void password_rules_apply_on_create_and_on_reset() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        long id = body(create(admin, "dave", "correct horse battery", "REVIEWER")).get("id").asLong();
        List<String> bad = List.of(
                "elevenchars",                    // 11 characters
                "é".repeat(37),                   // 37 characters but 74 bytes
                "            ",                   // whitespace only
                "dave",                           // too short and equal to the username
                "password1234", "Changeme1234", "123456789012");
        for (String pw : bad) {
            MvcResult c = create(admin, "newuser", pw, "REVIEWER");
            assertThat(c.getResponse().getStatus()).as("create " + pw).isEqualTo(400);
            assertThat(body(c).get("errors").has("password")).isTrue();
            assertThat(c.getResponse().getContentAsString()).doesNotContain(pw.trim().isEmpty() ? "~~" : pw);
            MvcResult r = call(PUT, "/api/admin/users/" + id + "/password", admin, Map.of("password", pw));
            assertThat(r.getResponse().getStatus()).as("reset " + pw).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE username = 'newuser'", Integer.class)).isZero();
        // a password equal to a long username is refused, 72 ASCII bytes pass, 73 bytes do not
        assertThat(create(admin, "averylongusername", "averylongusername", "REVIEWER").getResponse().getStatus()).isEqualTo(400);
        assertThat(create(admin, "okuser1", "x".repeat(72), "REVIEWER").getResponse().getStatus()).isEqualTo(201);
        assertThat(create(admin, "okuser2", "x".repeat(73), "REVIEWER").getResponse().getStatus()).isEqualTo(400);
        assertThat(call(PUT, "/api/admin/users/" + id + "/password", admin, Map.of("password", "x".repeat(73))).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void responses_and_audit_never_contain_passwords_or_hashes() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        long id = body(create(admin, "erin", "secret-phrase-one", "REVIEWER")).get("id").asLong();
        call(PUT, "/api/admin/users/" + id + "/password", admin, Map.of("password", "secret-phrase-two"));
        call(PUT, "/api/admin/users/" + id, admin, Map.of("role", "ADMIN", "enabled", true));
        String hash = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, id);
        List<String> rows = jdbc.queryForList("SELECT coalesce(detail,'') || action || coalesce(entity_id,'') FROM audit_log", String.class);
        assertThat(rows).isNotEmpty();
        for (String row : rows) assertThat(row).doesNotContain("secret-phrase").doesNotContain(hash).doesNotContain("$2a$");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'USER_PASSWORD_RESET'", Integer.class)).isEqualTo(1);
    }

    @Test
    void login_request_does_not_print_the_password() {
        assertThat(new com.openreconcile.auth.AuthController.LoginRequest("u", "hunter2-hunter2").toString())
                .doesNotContain("hunter2");
    }

    @Test
    void sessions_stop_working_after_disable() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MockHttpSession victim = sessionOfNewUser(admin, "vic", "REVIEWER");
        assertThat(call(GET, "/api/me", victim, null).getResponse().getStatus()).isEqualTo(200);
        post(admin, "/api/admin/users/" + userId("vic") + "/disable", null);
        assertThat(call(GET, "/api/me", victim, null).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void sessions_stop_working_after_a_role_change() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MockHttpSession other = sessionOfNewUser(admin, "adm2", "ADMIN");
        assertThat(call(GET, "/api/admin/ping", other, null).getResponse().getStatus()).isEqualTo(200);
        call(PUT, "/api/admin/users/" + userId("adm2"), admin, Map.of("role", "REVIEWER", "enabled", true));
        assertThat(call(GET, "/api/me", other, null).getResponse().getStatus()).isEqualTo(401);
        // after a new login the reviewer is no admin
        MockHttpSession again = loginWith("adm2", "correct horse battery");
        assertThat(call(GET, "/api/admin/ping", again, null).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void sessions_stop_working_after_a_password_reset() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MockHttpSession victim = sessionOfNewUser(admin, "vic", "REVIEWER");
        call(PUT, "/api/admin/users/" + userId("vic") + "/password", admin, Map.of("password", "another long passphrase"));
        assertThat(call(GET, "/api/me", victim, null).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void sessions_stop_working_after_delete() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MockHttpSession victim = sessionOfNewUser(admin, "vic", "REVIEWER");
        assertThat(call(DELETE, "/api/admin/users/" + userId("vic"), admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(GET, "/api/me", victim, null).getResponse().getStatus()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE username = 'vic'", Integer.class)).isZero();
    }

    @Test
    void a_user_with_history_cannot_be_deleted_only_disabled() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        long id = body(create(admin, "hist", "correct horse battery", "REVIEWER")).get("id").asLong();
        jdbc.update("INSERT INTO audit_log(user_name, action, entity, entity_id, at) VALUES ('hist', 'REVIEW_APPROVE', 'payment', '1', now())");
        MvcResult r = call(DELETE, "/api/admin/users/" + id, admin, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(r).get("error").asText()).containsIgnoringCase("disable");
        long id2 = body(create(admin, "hist2", "correct horse battery", "REVIEWER")).get("id").asLong();
        jdbc.update("INSERT INTO payment(source, amount, currency, date, status, return_entry, approved_by) VALUES ('STATEMENT', 1, 'INR', now(), 'APPROVED', false, 'hist2')");
        assertThat(call(DELETE, "/api/admin/users/" + id2, admin, null).getResponse().getStatus()).isEqualTo(409);
        jdbc.update("DELETE FROM payment WHERE approved_by = 'hist2'");
    }

    @Test
    void an_admin_cannot_disable_demote_or_delete_themselves() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        create(admin, "second", "correct horse battery", "ADMIN");
        long me = userId("boss");
        assertThat(call(POST, "/api/admin/users/" + me + "/disable", admin, null).getResponse().getStatus()).isEqualTo(409);
        assertThat(call(PUT, "/api/admin/users/" + me, admin, Map.of("role", "REVIEWER", "enabled", true)).getResponse().getStatus()).isEqualTo(409);
        assertThat(call(PUT, "/api/admin/users/" + me, admin, Map.of("role", "ADMIN", "enabled", false)).getResponse().getStatus()).isEqualTo(409);
        assertThat(call(DELETE, "/api/admin/users/" + me, admin, null).getResponse().getStatus()).isEqualTo(409);
        assertThat(call(GET, "/api/me", admin, null).getResponse().getStatus()).isEqualTo(200);
        // changing only the display name of oneself is fine, and so is resetting one's own password
        assertThat(call(PUT, "/api/admin/users/" + me, admin, Map.of("role", "ADMIN", "enabled", true, "displayName", "Boss")).getResponse().getStatus()).isEqualTo(200);
    }

    @Autowired UserAdminService adminService;

    @Test
    void the_last_admin_guard_holds_under_concurrency() throws Exception {
        long a = users.create("adma", PW, Role.ADMIN).getId();
        long b = users.create("admb", PW, Role.ADMIN).getId();
        for (int round = 0; round < 5; round++) {
            jdbc.update("UPDATE app_user SET enabled = true, role = 'ADMIN'");
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Boolean> f1 = pool.submit(() -> attempt(go, b, "adma"));
            Future<Boolean> f2 = pool.submit(() -> attempt(go, a, "admb"));
            go.countDown();
            boolean r1 = f1.get();
            boolean r2 = f2.get();
            pool.shutdown();
            assertThat(r1 && r2).as("both disables succeeded in round " + round).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE role = 'ADMIN' AND enabled", Integer.class)).isGreaterThanOrEqualTo(1);
        }
    }

    private boolean attempt(CountDownLatch go, long target, String actor) throws Exception {
        go.await();
        try {
            adminService.setEnabled(target, false, actor);
            return true;
        } catch (AdminException e) {
            assertThat(e.status()).isEqualTo(409);
            return false;
        }
    }

    @Test
    void the_only_admin_cannot_be_demoted_or_deleted_by_another_actor_name() throws Exception {
        long a = users.create("onlyadmin", PW, Role.ADMIN).getId();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adminService.setEnabled(a, false, "someone-else"))
                .isInstanceOf(AdminException.class).hasMessageContaining("last");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adminService.update(a, Role.REVIEWER, true, null, "someone-else"))
                .isInstanceOf(AdminException.class).hasMessageContaining("last");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> adminService.delete(a, "someone-else"))
                .isInstanceOf(AdminException.class).hasMessageContaining("last");
    }

    private MockHttpSession sessionOfNewUser(MockHttpSession admin, String name, String role) throws Exception {
        assertThat(create(admin, name, "correct horse battery", role).getResponse().getStatus()).isEqualTo(201);
        return loginWith(name, "correct horse battery");
    }
}
