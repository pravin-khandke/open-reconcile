package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.auth.Role;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

class ProfileAdminTest extends AdminTestBase {
    @Autowired SettingsService settings;
    @TempDir Path inbound;
    MockHttpSession admin;

    @BeforeEach
    void admin() throws Exception {
        admin = login("boss", Role.ADMIN);
        settings.set(SettingKey.INBOUND_PATH, inbound.toString(), "test");
    }

    @AfterEach
    void restore() {
        jdbc.update("DELETE FROM setting WHERE setting_key = 'INBOUND_PATH'");
    }

    static Map<String, Object> input(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("kind", "BANK_STATEMENT");
        m.put("format", "CSV");
        m.put("delimiter", ";");
        m.put("hasHeader", true);
        m.put("dateFormat", "dd/MM/yyyy");
        m.put("columnMap", new LinkedHashMap<>(Map.of("AMOUNT", "Amount", "DATE", "Value Date", "UTR", "Ref No")));
        return m;
    }

    static Map<String, Object> output(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("format", "CSV");
        m.put("delimiter", ";");
        m.put("header", true);
        m.put("dateFormat", "yyyy-MM-dd");
        m.put("encoding", "UTF-8");
        m.put("utf8Bom", false);
        m.put("decimalSeparator", ".");
        m.put("columns", List.of(Map.of("field", "PAYMENT_DATE", "label", "Date"), Map.of("field", "APPLIED_AMOUNT", "label", "Amount")));
        return m;
    }

    private MvcResult postInput(Map<String, Object> b) throws Exception {
        return call(POST, "/api/admin/input-profiles", admin, b);
    }

    private MvcResult postOutput(Map<String, Object> b) throws Exception {
        return call(POST, "/api/admin/output-profiles", admin, b);
    }

    @Test
    void input_profile_crud_with_versions() throws Exception {
        MvcResult c = postInput(input("HDFC Statement"));
        assertThat(c.getResponse().getStatus()).isEqualTo(201);
        long id = body(c).get("id").asLong();
        long v0 = body(c).get("version").asLong();
        assertThat(call(GET, "/api/admin/input-profiles", admin, null).getResponse().getContentAsString()).contains("HDFC Statement");
        assertThat(body(call(GET, "/api/admin/input-profiles/" + id, admin, null)).get("columnMap").get("UTR").asText()).isEqualTo("Ref No");

        Map<String, Object> upd = input("HDFC Statement v2");
        assertThat(call(PUT, "/api/admin/input-profiles/" + id, admin, upd).getResponse().getStatus()).isEqualTo(400); // version missing
        upd.put("version", v0);
        MvcResult u = call(PUT, "/api/admin/input-profiles/" + id, admin, upd);
        assertThat(u.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(u).get("version").asLong()).isGreaterThan(v0);
        assertThat(call(PUT, "/api/admin/input-profiles/" + id, admin, upd).getResponse().getStatus()).isEqualTo(409); // stale version
        assertThat(call(PUT, "/api/admin/input-profiles/99999", admin, upd).getResponse().getStatus()).isEqualTo(404);
        assertThat(call(DELETE, "/api/admin/input-profiles/" + id, admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(GET, "/api/admin/input-profiles/" + id, admin, null).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void input_profile_validation_reports_field_errors() throws Exception {
        record Case(String field, String key, Object value) {}
        List<Case> bad = List.of(
                new Case("dateFormat", "dateFormat", "not a date"), new Case("dateFormat", "dateFormat", "YYYY-MM-dd"),
                new Case("dateFormat", "dateFormat", "dd/MM/yyyy w"), new Case("dateFormat", "dateFormat", "dd/MM"),
                new Case("dateFormat", "dateFormat", "dd/MM/yyyy HH:mm"), new Case("dateFormat", "dateFormat", ""),
                new Case("delimiter", "delimiter", "ab"), new Case("delimiter", "delimiter", "x"), new Case("delimiter", "delimiter", null),
                new Case("kind", "kind", "OTHER"), new Case("format", "format", "PDF"), new Case("name", "name", "  "),
                new Case("name", "name", "a/b"), new Case("name", "name", "x".repeat(129)), new Case("name", "name", "bad\u0007name"),
                new Case("columnMap", "columnMap", Map.of()),
                new Case("columnMap", "columnMap.NOPE", Map.of("AMOUNT", "A", "DATE", "D", "NOPE", "X")),
                new Case("columnMap", "columnMap.AMOUNT", Map.of("AMOUNT", "  ", "DATE", "D")),
                new Case("columnMap", "columnMap.DATE", Map.of("AMOUNT", "A")));
        for (Case c : bad) {
            Map<String, Object> b = input("P " + System.nanoTime());
            b.put(c.field(), c.value());
            MvcResult r = postInput(b);
            assertThat(r.getResponse().getStatus()).as(c.key() + "=" + c.value()).isEqualTo(400);
            assertThat(body(r).get("errors").has(c.key())).as(c.key() + " in " + r.getResponse().getContentAsString()).isTrue();
        }
        // headerless profile needs column numbers
        Map<String, Object> nh = input("NoHeader");
        nh.put("hasHeader", false);
        assertThat(postInput(nh).getResponse().getStatus()).isEqualTo(400);
        nh.put("columnMap", Map.of("AMOUNT", "3", "DATE", "1"));
        assertThat(postInput(nh).getResponse().getStatus()).isEqualTo(201);
        // unknown top level field and wrong types
        Map<String, Object> extra = input("Extra");
        extra.put("surprise", 1);
        assertThat(postInput(extra).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(POST, "/api/admin/input-profiles", admin, "{\"name\":\"x\",\"hasHeader\":\"yes\"}").getResponse().getStatus()).isEqualTo(400);
        // XLSX ignores the delimiter
        Map<String, Object> x = input("Excel one");
        x.put("format", "XLSX");
        x.put("delimiter", null);
        MvcResult xr = postInput(x);
        assertThat(xr.getResponse().getStatus()).isEqualTo(201);
        assertThat(body(xr).get("delimiter").isNull()).isTrue();
    }

    @Test
    void profile_names_are_unique_ignoring_case() throws Exception {
        assertThat(postInput(input("Same Name")).getResponse().getStatus()).isEqualTo(201);
        assertThat(postInput(input("SAME name")).getResponse().getStatus()).isEqualTo(409);
        long other = body(postInput(input("Other"))).get("id").asLong();
        Map<String, Object> upd = input("same NAME");
        upd.put("version", 0);
        assertThat(call(PUT, "/api/admin/input-profiles/" + other, admin, upd).getResponse().getStatus()).isEqualTo(409);
        assertThat(postOutput(output("Out A")).getResponse().getStatus()).isEqualTo(201);
        assertThat(postOutput(output("out a")).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void an_input_profile_in_use_cannot_be_deleted() throws Exception {
        long id = body(postInput(input("Used"))).get("id").asLong();
        jdbc.update("INSERT INTO import_file(name, original_name, sha256, kind, status, input_profile_id) VALUES ('f.csv', 'f.csv', 'abc', 'BANK_STATEMENT', 'DONE', ?)", id);
        MvcResult r = call(DELETE, "/api/admin/input-profiles/" + id, admin, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        jdbc.update("DELETE FROM import_file WHERE sha256 = 'abc'");
        long id2 = body(postInput(input("Folder"))).get("id").asLong();
        Files.createDirectory(inbound.resolve("FOLDER"));
        assertThat(call(DELETE, "/api/admin/input-profiles/" + id2, admin, null).getResponse().getStatus()).isEqualTo(409);
        Map<String, Object> rename = input("Folder renamed");
        rename.put("version", 0);
        assertThat(call(PUT, "/api/admin/input-profiles/" + id2, admin, rename).getResponse().getStatus()).isEqualTo(409);
        Files.delete(inbound.resolve("FOLDER"));
        assertThat(call(DELETE, "/api/admin/input-profiles/" + id2, admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(DELETE, "/api/admin/input-profiles/" + id, admin, null).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void output_profile_crud_validation_and_delete_guards() throws Exception {
        MvcResult c = postOutput(output("ERP file"));
        assertThat(c.getResponse().getStatus()).isEqualTo(201);
        long id = body(c).get("id").asLong();
        Map<String, Object> upd = output("ERP file");
        upd.put("delimiter", "|");
        assertThat(call(PUT, "/api/admin/output-profiles/" + id, admin, upd).getResponse().getStatus()).isEqualTo(400);
        upd.put("version", body(c).get("version").asLong());
        MvcResult u = call(PUT, "/api/admin/output-profiles/" + id, admin, upd);
        assertThat(u.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(u).get("delimiter").asText()).isEqualTo("|");
        assertThat(body(u).get("version").asLong()).isGreaterThan(body(c).get("version").asLong());
        assertThat(call(PUT, "/api/admin/output-profiles/" + id, admin, upd).getResponse().getStatus()).isEqualTo(409);

        for (String[] bad : new String[][] {{"dateFormat", "YYYY-MM-dd"}, {"dateFormat", "yyyy MMMM EEEE"}, {"encoding", "KOI8-R"},
                {"delimiter", "ab"}, {"format", "PDF"}, {"decimalSeparator", ";"}}) {
            Map<String, Object> b = output("Bad " + bad[0] + bad[1].hashCode());
            b.put(bad[0], bad[1]);
            MvcResult r = postOutput(b);
            assertThat(r.getResponse().getStatus()).as(bad[0] + "=" + bad[1]).isEqualTo(400);
            assertThat(body(r).get("errors").has(bad[0])).as(r.getResponse().getContentAsString()).isTrue();
        }
        Map<String, Object> cols = output("Bad cols");
        cols.put("columns", List.of(Map.of("field", "NOPE", "label", "X")));
        MvcResult cr = postOutput(cols);
        assertThat(cr.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(cr).get("errors").has("columns")).isTrue();

        // used by an export batch
        jdbc.update("INSERT INTO export_batch(profile_id, file_name, row_count, payment_count, created_by) VALUES (?, 'x.csv', 0, 0, 'boss')", id);
        assertThat(call(DELETE, "/api/admin/output-profiles/" + id, admin, null).getResponse().getStatus()).isEqualTo(409);
        jdbc.update("DELETE FROM export_batch");
        assertThat(call(DELETE, "/api/admin/output-profiles/" + id, admin, null).getResponse().getStatus()).isEqualTo(200);
        // the last one stays
        long last = jdbc.queryForObject("SELECT id FROM output_profile", Long.class);
        MvcResult lr = call(DELETE, "/api/admin/output-profiles/" + last, admin, null);
        assertThat(lr.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(lr).get("code").asText()).isEqualTo("LAST_PROFILE");
    }

    // ---- import and export ----

    private MvcResult upload(String kind, byte[] bytes, boolean rename) throws Exception {
        return mvc.perform(multipart("/api/admin/" + kind + "-profiles/import" + (rename ? "?rename=true" : ""))
                .file(new MockMultipartFile("file", "p.json", "application/json", bytes)).session(admin)
                .header("X-Requested-With", "XMLHttpRequest")).andReturn();
    }

    private byte[] export(String kind, long id) throws Exception {
        MvcResult r = call(GET, "/api/admin/" + kind + "-profiles/" + id + "/export", admin, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getContentType()).startsWith("application/json");
        assertThat(r.getResponse().getHeader("Content-Disposition")).startsWith("attachment").contains(".json");
        return r.getResponse().getContentAsByteArray();
    }

    @Test
    void profile_json_export_then_import_round_trips() throws Exception {
        long in = body(postInput(input("Bank - One: Ünï"))).get("id").asLong();
        long out = body(postOutput(output("ERP Export"))).get("id").asLong();
        byte[] inJson = export("input", in);
        byte[] outJson = export("output", out);
        String text = new String(inJson, StandardCharsets.UTF_8);
        assertThat(text).contains("\"schemaVersion\" : 1").doesNotContain("\"id\"").doesNotContain("\"version\"").doesNotContain("\"path\"");
        assertThat(call(GET, "/api/admin/input-profiles/" + in + "/export", admin, null).getResponse().getHeader("Content-Disposition"))
                .contains("bank-one-n").doesNotContain("/");
        assertThat(new String(outJson, StandardCharsets.UTF_8)).doesNotContain("\"id\"").doesNotContain("\"version\"");

        assertThat(call(DELETE, "/api/admin/input-profiles/" + in, admin, null).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(DELETE, "/api/admin/output-profiles/" + out, admin, null).getResponse().getStatus()).isEqualTo(200);
        MvcResult i2 = upload("input", inJson, false);
        MvcResult o2 = upload("output", outJson, false);
        assertThat(i2.getResponse().getStatus()).isEqualTo(201);
        assertThat(o2.getResponse().getStatus()).isEqualTo(201);
        assertThat(export("input", body(i2).get("id").asLong())).isEqualTo(inJson);
        assertThat(export("output", body(o2).get("id").asLong())).isEqualTo(outJson);

        // the same name again: 409, or renamed on request
        assertThat(upload("input", inJson, false).getResponse().getStatus()).isEqualTo(409);
        MvcResult renamed = upload("input", inJson, true);
        assertThat(renamed.getResponse().getStatus()).isEqualTo(201);
        assertThat(body(renamed).get("name").asText()).isEqualTo("Bank - One: Ünï (2)");
        assertThat(body(upload("input", inJson, true)).get("name").asText()).endsWith("(3)");
        assertThat(body(upload("output", outJson, true)).get("name").asText()).isEqualTo("ERP Export (2)");
        assertThat(upload("output", outJson, false).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void imports_are_strict_and_bounded() throws Exception {
        long in = body(postInput(input("Strict"))).get("id").asLong();
        String ok = new String(export("input", in), StandardCharsets.UTF_8);
        call(DELETE, "/api/admin/input-profiles/" + in, admin, null);
        assertThat(upload("input", ok.replace("\"name\"", "\"surprise\" : 1, \"name\"").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ok.replace("\"schemaVersion\" : 1", "\"schemaVersion\" : 2").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ok.replace("\"schemaVersion\" : 1,", "").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ok.replace("INPUT_PROFILE", "OUTPUT_PROFILE").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ok.replace("dd/MM/yyyy", "YYYY").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ok.replace("\"AMOUNT\"", "\"EVIL\"").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", "not json".getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", (ok + " trailing").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", new byte[0], false).getResponse().getStatus()).isEqualTo(400);
        assertThat(upload("input", ("{\"name\":\"" + "x".repeat(300 * 1024) + "\"}").getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(413);
        String dup = ok.replace("\"name\"", "\"name\" : \"a\", \"name\"");
        assertThat(upload("input", dup.getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM input_profile", Integer.class)).isZero();
        assertThat(upload("input", ok.getBytes(StandardCharsets.UTF_8), false).getResponse().getStatus()).isEqualTo(201);
    }
}
