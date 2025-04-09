package com.openreconcile.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;

import com.fasterxml.jackson.databind.JsonNode;
import com.openreconcile.auth.Role;
import com.openreconcile.ingest.plugin.ParserRegistry;
import com.openreconcile.plugin.api.FileTypePlugin;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

class PluginAdminTest extends AdminTestBase {
    @Autowired ParserRegistry registry;
    @Autowired SettingsService settings;
    @TempDir Path pluginDir;
    @TempDir Path work;

    @BeforeEach
    void plugins() throws Exception {
        buildJar("good.jar", "gooddemo");
        Files.write(pluginDir.resolve("broken.jar"), "this is not a jar".getBytes(StandardCharsets.UTF_8));
        settings.set(SettingKey.PLUGIN_PATH, pluginDir.toString(), "test");
        registry.reload();
    }

    @AfterEach
    void restore() {
        jdbc.update("DELETE FROM setting WHERE setting_key = 'PLUGIN_PATH'");
        jdbc.update("DELETE FROM plugin_state");
        registry.reload();
    }

    private void buildJar(String jarName, String id) throws Exception {
        String src = """
                package demo;
                import com.openreconcile.plugin.api.*;
                import java.util.*;
                public class DemoPlugin implements FileTypePlugin {
                    public String id() { return "%s"; }
                    public String name() { return "Demo plugin"; }
                    public String version() { return "9.9"; }
                    public List<String> fileTypes() { return List.of(".demo"); }
                    public boolean supports(FileSample s) { return false; }
                    public ParseResult parse(java.io.InputStream in, ParseContext ctx) { throw new UnsupportedOperationException(); }
                }
                """.formatted(id);
        Path srcDir = Files.createDirectories(work.resolve("src/demo"));
        Path java = srcDir.resolve("DemoPlugin.java");
        Files.writeString(java, src);
        Path classes = Files.createDirectories(work.resolve("classes"));
        Path api = Path.of(FileTypePlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-classpath", api.toString(), "-d", classes.toString(), java.toString());
        assertThat(rc).isZero();
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(pluginDir.resolve(jarName)))) {
            out.putNextEntry(new JarEntry("META-INF/services/" + FileTypePlugin.class.getName()));
            out.write("demo.DemoPlugin\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new JarEntry("demo/DemoPlugin.class"));
            out.write(Files.readAllBytes(classes.resolve("demo/DemoPlugin.class")));
            out.closeEntry();
        }
    }

    private JsonNode find(JsonNode list, String id) {
        for (JsonNode n : list) if (n.get("id").asText().equals(id)) return n;
        throw new AssertionError("no plugin " + id);
    }

    private int toggle(MockHttpSession s, String id, boolean enabled) throws Exception {
        return call(PUT, "/api/admin/plugins/" + id + "/enabled", s, Map.of("enabled", enabled)).getResponse().getStatus();
    }

    @Test
    void plugin_list_shows_load_error_and_disable_works() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        MvcResult r = call(GET, "/api/admin/plugins", admin, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        JsonNode list = body(r);
        JsonNode good = find(list, "gooddemo");
        assertThat(good.get("source").asText()).isEqualTo("JAR");
        assertThat(good.get("version").asText()).isEqualTo("9.9");
        assertThat(good.get("enabled").asBoolean()).isTrue();
        assertThat(good.get("fileTypes").get(0).asText()).isEqualTo(".demo");
        assertThat(good.get("loadError").isNull()).isTrue();
        JsonNode bad = find(list, "jar:broken.jar");
        assertThat(bad.get("loadError").asText()).isNotBlank();
        assertThat(bad.get("toggleable").asBoolean()).isFalse();
        assertThat(bad.get("loadError").asText()).doesNotContain(pluginDir.toString());
        String builtin = null;
        for (JsonNode n : list) if (n.get("source").asText().equals("BUILTIN")) builtin = n.get("id").asText();
        assertThat(builtin).isNotNull();

        assertThat(toggle(admin, "gooddemo", false)).isEqualTo(200);
        assertThat(find(body(call(GET, "/api/admin/plugins", admin, null)), "gooddemo").get("enabled").asBoolean()).isFalse();
        assertThat(registry.list().stream().filter(i -> i.id().equals("gooddemo")).findFirst().orElseThrow().enabled()).isFalse();
        assertThat(toggle(admin, builtin, false)).isEqualTo(200);
        assertThat(toggle(admin, builtin, true)).isEqualTo(200);
        assertThat(toggle(admin, "gooddemo", true)).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'PLUGIN_DISABLED'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'PLUGIN_ENABLED'", Integer.class)).isEqualTo(2);
    }

    @Test
    void unknown_failed_and_last_parser_cannot_be_toggled() throws Exception {
        MockHttpSession admin = login("boss", Role.ADMIN);
        assertThat(toggle(admin, "no-such-plugin", false)).isEqualTo(404);
        assertThat(toggle(admin, "jar:broken.jar", true)).isEqualTo(409);
        assertThat(toggle(admin, "jar:broken.jar", false)).isEqualTo(409);
        assertThat(call(PUT, "/api/admin/plugins/gooddemo/enabled", admin, Map.of()).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(PUT, "/api/admin/plugins/gooddemo/enabled", admin, "{\"enabled\":\"yes\"}").getResponse().getStatus()).isEqualTo(400);
        JsonNode list = body(call(GET, "/api/admin/plugins", admin, null));
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (JsonNode n : list) if (n.get("loadError").isNull()) ids.add(n.get("id").asText());
        for (int i = 0; i < ids.size() - 1; i++) assertThat(toggle(admin, ids.get(i), false)).isEqualTo(200);
        MvcResult last = call(PUT, "/api/admin/plugins/" + ids.get(ids.size() - 1) + "/enabled", admin, Map.of("enabled", false));
        assertThat(last.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(last).get("error").asText()).containsIgnoringCase("at least one");
    }
}
