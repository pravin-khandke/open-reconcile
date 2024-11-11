package com.openreconcile.ingest.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.plugin.api.FileSample;
import com.openreconcile.plugin.api.FileTypePlugin;
import com.openreconcile.plugin.api.ParseContext;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class PluginLoaderTest extends AbstractPostgresTest {
    @Autowired PluginStateRepository stateRepo;
    @TempDir Path pluginDir;
    @TempDir Path work;

    @BeforeEach
    void cleanState() {
        stateRepo.deleteAll();
    }

    private ParserRegistry registry() {
        return new ParserRegistry(new PluginLoader(() -> pluginDir.toString()), List.of(), stateRepo);
    }

    private static FileSample sample(String name) {
        return new FileSample(name, "hello".getBytes(StandardCharsets.UTF_8));
    }

    /** Compiles a tiny plugin against the plugin-api classes and packs it into a jar in the plugin folder. */
    private Path buildJar(String jarName, String id, String ext, boolean ctorThrows, boolean supportsThrows,
                          boolean returnEntry) throws Exception {
        String cls = "Plugin" + Math.abs(jarName.hashCode());
        String src = """
                package testplugin;
                import com.openreconcile.plugin.api.*;
                import java.io.InputStream;
                import java.math.BigDecimal;
                import java.time.LocalDate;
                import java.util.List;
                public class %1$s implements FileTypePlugin {
                    public %1$s() { if (%4$b) throw new IllegalStateException("constructor boom"); }
                    public String id() { return "%2$s"; }
                    public String name() { return "Test plugin %2$s"; }
                    public String version() { return "1.2.3"; }
                    public boolean supports(FileSample s) {
                        if (%5$b) throw new IllegalStateException("supports boom");
                        return s.filename().endsWith("%3$s");
                    }
                    public ParseResult parse(InputStream in, ParseContext ctx) {
                        PaymentRecord p = new PaymentRecord(new BigDecimal("10.00"), "USD", LocalDate.of(2025, 1, 2),
                                "REF1", null, null, "test", "payer", Direction.CREDIT, %6$b, null, "STATEMENT");
                        return ParseResult.ofPayments(List.of(p));
                    }
                }
                """.formatted(cls, id, ext, ctorThrows, supportsThrows, returnEntry);
        Path srcDir = Files.createDirectories(work.resolve(jarName + "-src/testplugin"));
        Path java = srcDir.resolve(cls + ".java");
        Files.writeString(java, src);
        Path classes = Files.createDirectories(work.resolve(jarName + "-classes"));
        String apiPath = Path.of(FileTypePlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toString();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int rc = compiler.run(null, null, null, "-classpath", apiPath, "-d", classes.toString(), java.toString());
        assertThat(rc).isZero();
        Path jar = pluginDir.resolve(jarName);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/services/" + FileTypePlugin.class.getName()));
            out.write(("testplugin." + cls + "\n").getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new JarEntry("testplugin/" + cls + ".class"));
            out.write(Files.readAllBytes(classes.resolve("testplugin/" + cls + ".class")));
            out.closeEntry();
        }
        return jar;
    }

    private static PluginInfo info(ParserRegistry r, String id) {
        return r.list().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void loads_test_plugin_jar_from_folder() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        PluginInfo i = info(r, "alpha");
        assertThat(i.name()).isEqualTo("Test plugin alpha");
        assertThat(i.version()).isEqualTo("1.2.3");
        assertThat(i.builtin()).isFalse();
        assertThat(i.enabled()).isTrue();
        assertThat(i.loadError()).isNull();
    }

    @Test
    void broken_jar_listed_with_error_and_app_still_starts() throws Exception {
        Files.writeString(pluginDir.resolve("garbage.jar"), "this is not a zip file");
        buildJar("good.jar", "good", ".good", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        PluginInfo bad = info(r, "garbage");
        assertThat(bad.enabled()).isFalse();
        assertThat(bad.loadError()).isNotBlank();
        assertThat(info(r, "good").loadError()).isNull();
        assertThat(r.pick(sample("x.good"))).isPresent();
    }

    @Test
    void registry_picks_plugin_by_supports() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", false, false, false);
        buildJar("beta.jar", "beta", ".bet", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("file.alp")).orElseThrow().id()).isEqualTo("alpha");
        assertThat(r.pick(sample("file.bet")).orElseThrow().id()).isEqualTo("beta");
        assertThat(r.pick(sample("file.zzz"))).isEmpty();
    }

    @Test
    void ties_are_broken_by_plugin_id() throws Exception {
        buildJar("zed.jar", "zed", ".same", false, false, false);
        buildJar("aaa.jar", "aaa", ".same", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("f.same")).orElseThrow().id()).isEqualTo("aaa");
    }

    @Test
    void disabled_plugin_is_not_picked() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        r.setEnabled("alpha", false);

        assertThat(r.pick(sample("file.alp"))).isEmpty();
        assertThat(info(r, "alpha").enabled()).isFalse();
        r.setEnabled("alpha", true);
        assertThat(r.pick(sample("file.alp"))).isPresent();
    }

    @Test
    void set_enabled_on_unknown_id_fails_clearly() {
        ParserRegistry r = registry();
        r.reload();
        assertThatThrownBy(() -> r.setEnabled("nope", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nope");
    }

    @Test
    void disabled_state_persists_across_registry_instances() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", false, false, false);
        ParserRegistry first = registry();
        first.reload();
        first.setEnabled("alpha", false);

        ParserRegistry second = registry();
        second.reload();

        assertThat(info(second, "alpha").enabled()).isFalse();
        assertThat(second.pick(sample("file.alp"))).isEmpty();
    }

    @Test
    void duplicate_plugin_id_second_jar_reports_error_and_first_still_works() throws Exception {
        buildJar("one.jar", "dup", ".dup", false, false, false);
        buildJar("two.jar", "dup", ".dup", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "dup").loadError()).isNull();
        PluginInfo second = info(r, "two");
        assertThat(second.loadError()).contains("dup");
        assertThat(second.enabled()).isFalse();
        assertThat(r.pick(sample("f.dup"))).isPresent();
    }

    @Test
    void jar_whose_constructor_throws_is_reported() throws Exception {
        buildJar("boom.jar", "boom", ".boom", true, false, false);
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "boom").loadError()).isNotBlank();
        assertThat(r.pick(sample("f.boom"))).isEmpty();
    }

    @Test
    void jar_without_service_file_is_reported() throws Exception {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(pluginDir.resolve("empty.jar")))) {
            out.putNextEntry(new JarEntry("readme.txt"));
            out.write("hi".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "empty").loadError()).contains("META-INF/services");
    }

    @Test
    void non_jar_file_in_folder_is_ignored() throws Exception {
        Files.writeString(pluginDir.resolve("notes.txt"), "not a plugin");
        Files.createDirectory(pluginDir.resolve("sub.jar.d"));
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.list()).isEmpty();
    }

    @Test
    void missing_plugin_folder_is_not_an_error() {
        ParserRegistry r = new ParserRegistry(new PluginLoader(() -> pluginDir.resolve("absent").toString()),
                List.of(), stateRepo);
        r.reload();
        assertThat(r.list()).isEmpty();
    }

    @Test
    void plugin_whose_supports_throws_is_skipped() throws Exception {
        buildJar("angry.jar", "angry", ".x", false, true, false);
        buildJar("calm.jar", "calm", ".x", false, false, false);
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("f.x")).orElseThrow().id()).isEqualTo("calm");
    }

    @Test
    void reload_picks_up_new_jar_and_drops_removed_one_and_closes_its_loader() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", false, false, false);
        PluginLoader loader = new PluginLoader(() -> pluginDir.toString());
        ParserRegistry r = new ParserRegistry(loader, List.of(), stateRepo);
        r.reload();
        List<PluginLoader.LoadedJar> before = loader.snapshot();
        assertThat(before).hasSize(1);
        PluginLoader.LoadedJar alpha = before.get(0);

        buildJar("beta.jar", "beta", ".bet", false, false, false);
        r.reload();
        assertThat(r.pick(sample("f.bet"))).isPresent();
        assertThat(alpha.isClosed()).isFalse();
        assertThat(loader.snapshot()).contains(alpha);

        Files.delete(pluginDir.resolve("alpha.jar"));
        r.reload();
        assertThat(r.pick(sample("f.alp"))).isEmpty();
        assertThat(r.list()).extracting(PluginInfo::id).containsExactly("beta");
        assertThat(alpha.isClosed()).isTrue();
    }

    @Test
    void plugin_returned_return_entry_is_flagged() throws Exception {
        buildJar("ret.jar", "ret", ".ret", false, false, true);
        ParserRegistry r = registry();
        r.reload();

        Optional<FileTypePlugin> p = r.pick(sample("f.ret"));
        ParseResult result = p.orElseThrow().parse(new ByteArrayInputStream(new byte[0]), ParseContext.empty());
        PaymentRecord rec = result.payments().get(0);
        assertThat(rec.returnEntry()).isTrue();
        assertThat(rec.sourceType()).isEqualTo("STATEMENT");
    }

    @Test
    void plugin_api_records_copy_their_inputs() throws IOException {
        List<String> warnings = new java.util.ArrayList<>(List.of("w"));
        ParseResult res = new ParseResult(null, null, null, warnings);
        warnings.add("later");
        assertThat(res.payments()).isEmpty();
        assertThat(res.warnings()).containsExactly("w");
        assertThatThrownBy(() -> res.warnings().add("x")).isInstanceOf(UnsupportedOperationException.class);

        byte[] bytes = {1, 2};
        FileSample s = new FileSample("a", bytes);
        bytes[0] = 9;
        assertThat(s.firstBytes()[0]).isEqualTo((byte) 1);
        assertThat(new ParseContext(Map.of("a", "b")).option("a")).isEqualTo("b");
    }
}
