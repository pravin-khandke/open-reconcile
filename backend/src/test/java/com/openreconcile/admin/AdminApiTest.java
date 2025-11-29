package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.openreconcile.auth.Role;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** Cross cutting rules of every /api/admin route: roles, the AJAX header, bounded bodies and the audit trail. */
class AdminApiTest extends AdminTestBase {
    private record Route(HttpMethod method, String path, boolean multipart, boolean mutating) {}

    private static final String JSON_BODY = "{\"enabled\":true}";

    private static final List<Route> ROUTES = List.of(
            new Route(GET, "/api/admin/users", false, false),
            new Route(GET, "/api/admin/users/1", false, false),
            new Route(POST, "/api/admin/users", false, true),
            new Route(PUT, "/api/admin/users/1", false, true),
            new Route(POST, "/api/admin/users/1/disable", false, true),
            new Route(POST, "/api/admin/users/1/enable", false, true),
            new Route(PUT, "/api/admin/users/1/password", false, true),
            new Route(DELETE, "/api/admin/users/1", false, true),
            new Route(GET, "/api/admin/input-profiles", false, false),
            new Route(GET, "/api/admin/input-profiles/1", false, false),
            new Route(POST, "/api/admin/input-profiles", false, true),
            new Route(PUT, "/api/admin/input-profiles/1", false, true),
            new Route(DELETE, "/api/admin/input-profiles/1", false, true),
            new Route(GET, "/api/admin/input-profiles/1/export", false, false),
            new Route(POST, "/api/admin/input-profiles/import", true, true),
            new Route(GET, "/api/admin/output-profiles", false, false),
            new Route(GET, "/api/admin/output-profiles/1", false, false),
            new Route(POST, "/api/admin/output-profiles", false, true),
            new Route(PUT, "/api/admin/output-profiles/1", false, true),
            new Route(DELETE, "/api/admin/output-profiles/1", false, true),
            new Route(GET, "/api/admin/output-profiles/1/export", false, false),
            new Route(POST, "/api/admin/output-profiles/import", true, true),
            new Route(GET, "/api/admin/plugins", false, false),
            new Route(PUT, "/api/admin/plugins/abc/enabled", false, true),
            new Route(GET, "/api/admin/settings", false, false),
            new Route(PUT, "/api/admin/settings", false, true));

    private AbstractMockHttpServletRequestBuilder<?> build(Route r, MockHttpSession s, boolean ajax) {
        AbstractMockHttpServletRequestBuilder<?> b;
        if (r.multipart()) {
            b = multipart(r.path()).file(new MockMultipartFile("file", "p.json", "application/json", "{}".getBytes()));
        } else {
            b = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(r.method(), r.path());
        }
        if (s != null) b.session(s);
        if (ajax) b.header("X-Requested-With", "XMLHttpRequest");
        if (!r.multipart() && r.mutating() && r.method() != DELETE) b.contentType("application/json").content(JSON_BODY);
        return b;
    }

    @Test
    void reviewer_blocked_on_all_admin_endpoints() throws Exception {
        MockHttpSession reviewer = login("rev", Role.REVIEWER);
        for (Route r : ROUTES) {
            assertThat(mvc.perform(build(r, reviewer, true)).andReturn().getResponse().getStatus())
                    .as("reviewer " + r.method() + " " + r.path()).isEqualTo(403);
            assertThat(mvc.perform(build(r, null, true)).andReturn().getResponse().getStatus())
                    .as("anonymous " + r.method() + " " + r.path()).isEqualTo(401);
        }
        // nothing was changed by the blocked calls
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user", Integer.class)).isEqualTo(1);
    }

    @Test
    void every_mutating_admin_endpoint_needs_the_ajax_header() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        int checked = 0;
        for (Route r : ROUTES) {
            if (!r.mutating()) continue;
            MvcResult res = mvc.perform(build(r, admin, false)).andReturn();
            assertThat(res.getResponse().getStatus()).as(r.method() + " " + r.path()).isEqualTo(403);
            assertThat(res.getResponse().getContentAsString()).contains("X-Requested-With");
            checked++;
        }
        assertThat(checked).isEqualTo(16);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user", Integer.class)).isEqualTo(1);
    }

    @Test
    void oversized_bodies_are_refused() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        String big = "{\"username\":\"" + "a".repeat(70 * 1024) + "\"}";
        assertThat(call(POST, "/api/admin/users", admin, big).getResponse().getStatus()).isEqualTo(413);
    }

    @Test
    void error_responses_have_no_stack_trace() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        for (MvcResult r : List.of(call(GET, "/api/admin/users/abc", admin, null), call(POST, "/api/admin/users", admin, "{bad json"),
                call(GET, "/api/admin/users/424242", admin, null), call(PUT, "/api/admin/plugins/zzz/enabled", admin, Map.of("enabled", true)))) {
            String text = r.getResponse().getContentAsString();
            assertThat(text).doesNotContain("Exception").doesNotContain("at com.").doesNotContain("org.springframework");
            assertThat(r.getResponse().getStatus()).isBetween(400, 404);
        }
    }

    @Test
    void changes_are_audited() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        long user = body(call(POST, "/api/admin/users", admin, Map.of("username", "zed", "password", "correct horse battery", "role", "REVIEWER"))).get("id").asLong();
        call(PUT, "/api/admin/users/" + user, admin, Map.of("role", "ADMIN", "enabled", true, "displayName", "Zed"));
        call(POST, "/api/admin/users/" + user + "/disable", admin, null);
        call(POST, "/api/admin/users/" + user + "/enable", admin, null);
        call(PUT, "/api/admin/users/" + user + "/password", admin, Map.of("password", "another long passphrase"));

        long in = body(call(POST, "/api/admin/input-profiles", admin, ProfileAdminTest.input("Audited in"))).get("id").asLong();
        Map<String, Object> upd = ProfileAdminTest.input("Audited in");
        upd.put("dateFormat", "yyyy-MM-dd");
        upd.put("version", 0);
        call(PUT, "/api/admin/input-profiles/" + in, admin, upd);
        long out = body(call(POST, "/api/admin/output-profiles", admin, ProfileAdminTest.output("Audited out"))).get("id").asLong();
        Map<String, Object> uo = ProfileAdminTest.output("Audited out");
        uo.put("delimiter", ",");
        uo.put("version", 0);
        call(PUT, "/api/admin/output-profiles/" + out, admin, uo);
        call(DELETE, "/api/admin/output-profiles/" + out, admin, null);
        call(DELETE, "/api/admin/input-profiles/" + in, admin, null);
        call(DELETE, "/api/admin/users/" + user, admin, null); // refused: has audit history? no, history is by the user name

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT user_name, action, entity, entity_id, detail FROM audit_log ORDER BY id");
        List<String> actions = rows.stream().map(m -> (String) m.get("action")).toList();
        assertThat(actions).containsSubsequence("USER_CREATED", "USER_UPDATED", "USER_UPDATED", "USER_UPDATED", "USER_PASSWORD_RESET",
                "INPUT_PROFILE_CREATED", "INPUT_PROFILE_UPDATED", "OUTPUT_PROFILE_CREATED", "OUTPUT_PROFILE_UPDATED",
                "OUTPUT_PROFILE_DELETED", "INPUT_PROFILE_DELETED", "USER_DELETED");
        assertThat(rows).allSatisfy(m -> {
            assertThat(m.get("user_name")).isEqualTo("boss");
            assertThat((String) m.get("entity_id")).isNotBlank();
        });
        String update = rows.stream().filter(m -> m.get("action").equals("INPUT_PROFILE_UPDATED")).map(m -> (String) m.get("detail")).findFirst().orElseThrow();
        assertThat(update).contains("dateFormat").contains("dd/MM/yyyy").contains("yyyy-MM-dd").doesNotContain("columnMap");
        String role = rows.stream().filter(m -> m.get("action").equals("USER_UPDATED")).map(m -> (String) m.get("detail")).findFirst().orElseThrow();
        assertThat(role).contains("\"role\"").contains("REVIEWER").contains("ADMIN");
        for (Map<String, Object> m : rows) assertThat(String.valueOf(m.get("detail"))).doesNotContain("$2").doesNotContain("passphrase").doesNotContain("horse");
    }
}
