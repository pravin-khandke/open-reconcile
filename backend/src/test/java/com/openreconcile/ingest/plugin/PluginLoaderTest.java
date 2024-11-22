package com.openreconcile.ingest.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.openreconcile.plugin.api.CustomerRecord;
import com.openreconcile.plugin.api.ParseException;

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

    @Autowired NachaPlugin nacha;
    @Autowired TabularPlugin tabular;

    private ParserRegistry registry() {
        return new ParserRegistry(new PluginLoader(() -> pluginDir.toString()), List.of(nacha, tabular), stateRepo);
    }

    private static List<PluginInfo> jarInfos(ParserRegistry r) {
        return r.list().stream().filter(i -> !i.builtin()).toList();
    }

    private static FileSample sample(String name) {
        return new FileSample(name, "hello".getBytes(StandardCharsets.UTF_8));
    }

    private static final String LIB_SOURCE = """
            package testlib;
            public class Greeter {
                public static String greet(String who) { return "hello " + who; }
            }
            """;

    private static final String PLUGIN_SOURCE = """
            package testplugin;
            import com.openreconcile.plugin.api.*;
            import java.io.InputStream;
            import java.math.BigDecimal;
            import java.nio.file.*;
            import java.time.LocalDate;
            import java.util.*;
            public class @CLS@ implements FileTypePlugin {
                static final String MODE = "@MODE@";
                public @CLS@() { if (MODE.equals("ctor-throws")) throw new IllegalStateException("constructor boom"); }
                public String id() { return "@ID@"; }
                public String name() { return "Test plugin @ID@"; }
                public String version() { return "1.2.3"; }
                public List<String> fileTypes() { return List.of("@EXT@"); }
                private boolean recurse(int n) { return recurse(n + 1) && n > 0; }
                public boolean supports(FileSample s) {
                    if (MODE.equals("supports-throws")) throw new IllegalStateException("supports boom");
                    if (MODE.equals("supports-recurse")) return recurse(0);
                    if (MODE.equals("supports-hang")) {
                        try { Thread.sleep(60000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                        return false;
                    }
                    if (MODE.equals("supports-spin")) {
                        Path flag = Path.of("@FLAG@");
                        long end = System.nanoTime() + 20_000_000_000L;
                        while (!Files.exists(flag) && System.nanoTime() < end) { }
                    }
                    return s.filename().endsWith("@EXT@");
                }
                public ParseResult parse(InputStream in, ParseContext ctx) throws ParseException {
                    if (MODE.equals("parse-runtime")) throw new IllegalStateException("kaboom");
                    if (MODE.equals("parse-linkage")) throw new NoClassDefFoundError("missing/Thing");
                    List<String> warnings = new ArrayList<>();
                    if (MODE.equals("probe")) {
                        for (String n : ctx.options().getOrDefault("probes", "").split(",")) {
                            try { Class.forName(n, false, getClass().getClassLoader()); warnings.add("ok:" + n); }
                            catch (ClassNotFoundException e) { warnings.add("cnf:" + n); }
                        }
                        warnings.add("tccl:" + (Thread.currentThread().getContextClassLoader() == getClass().getClassLoader()));
                    }
                    if (MODE.equals("block")) {
                        try {
                            Path gate = Path.of(ctx.options().get("gate"));
                            Files.writeString(Path.of(gate + ".started"), "x");
                            for (int i = 0; i < 500 && !Files.exists(gate); i++) Thread.sleep(20);
                        } catch (Exception e) { throw new ParseException("block failed: " + e, 0, e); }
                        warnings.add(Helper.hello());
                    }
                    if (MODE.equals("lib")) warnings.add(testlib.Greeter.greet("x"));
                    BigDecimal amount = new BigDecimal("10.00");
                    if (MODE.equals("evil-amount")) amount = new Evil();
                    List<InvoiceRecord> invoices = new ArrayList<>();
                    if (MODE.equals("invoice-no-amount")) {
                        invoices.add(new InvoiceRecord("I1", "C1", null, "USD", LocalDate.of(2025, 1, 2), null));
                    }
                    if (MODE.equals("invoice-no-currency")) {
                        invoices.add(new InvoiceRecord("I1", "C1", new BigDecimal("5"), " ", LocalDate.of(2025, 1, 2), null));
                    }
                    if (MODE.equals("invalid-record")) amount = null;
                    if (MODE.equals("negative-credit")) amount = new BigDecimal("-5.00");
                    PaymentRecord p = new PaymentRecord(amount, "USD", LocalDate.of(2025, 1, 2), "REF1", null, null,
                            "test", "payer", Direction.CREDIT, MODE.equals("return-entry"), null, "STATEMENT");
                    return new ParseResult(List.of(p), invoices, null, warnings);
                }
                static class Helper { static String hello() { return "helper-loaded"; } }
                static class Evil extends BigDecimal {
                    Evil() { super("1"); }
                    @Override public int signum() { throw new IllegalStateException("evil signum"); }
                }
            }
            """;

    private Path releaseFlag(String id) {
        return work.resolve("release-" + id);
    }

    private static long threadsNamed(String name) {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.isAlive() && t.getName().equals(name))
                .count();
    }

    /** Lets the spinning plugins finish and waits (bounded) for their threads, so tests leave no CPU burners. */
    private void releaseAll(String... ids) throws Exception {
        for (String id : ids) Files.writeString(releaseFlag(id), "go");
        for (int i = 0; i < 200; i++) {
            boolean any = Thread.getAllStackTraces().keySet().stream()
                    .anyMatch(t -> t.isAlive() && t.getName().startsWith("plugin-supports-"));
            if (!any) return;
            Thread.sleep(50);
        }
    }

    private Path buildJar(String jarName, String id, String ext, String mode) throws Exception {
        return buildJar(jarName, id, ext, mode, false);
    }

    /** Compiles a tiny plugin against the plugin-api classes and packs it into a jar in the plugin folder. */
    private Path buildJar(String jarName, String id, String ext, String mode, boolean bundleApi) throws Exception {
        String cls = "Plugin" + Math.abs(jarName.hashCode());
        String src = PLUGIN_SOURCE.replace("@CLS@", cls).replace("@ID@", id).replace("@EXT@", ext)
                .replace("@MODE@", mode).replace("@FLAG@", releaseFlag(id).toString());
        Path srcDir = Files.createDirectories(work.resolve(jarName + "-src"));
        Path java = Files.createDirectories(srcDir.resolve("testplugin")).resolve(cls + ".java");
        Files.writeString(java, src);
        Path lib = Files.createDirectories(srcDir.resolve("testlib")).resolve("Greeter.java");
        Files.writeString(lib, LIB_SOURCE);
        Path classes = Files.createDirectories(work.resolve(jarName + "-classes"));
        Path apiLocation = Path.of(FileTypePlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        int rc = compiler.run(null, null, null, "-classpath", apiLocation.toString(), "-d", classes.toString(),
                java.toString(), lib.toString());
        assertThat(rc).isZero();
        Path jar = pluginDir.resolve(jarName);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/services/" + FileTypePlugin.class.getName()));
            out.write(("testplugin." + cls + "\n").getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            try (var files = Files.walk(classes)) {
                for (Path f : files.filter(Files::isRegularFile).toList()) {
                    out.putNextEntry(new JarEntry(classes.relativize(f).toString().replace('\\', '/')));
                    out.write(Files.readAllBytes(f));
                    out.closeEntry();
                }
            }
            if (bundleApi) copyApiClasses(apiLocation, out);
        }
        return jar;
    }

    /** Puts a private copy of the plugin-api classes into the jar, as a careless plugin author might. */
    private static void copyApiClasses(Path apiLocation, JarOutputStream out) throws IOException {
        String prefix = "com/openreconcile/plugin/api/";
        if (Files.isDirectory(apiLocation)) {
            try (var files = Files.walk(apiLocation.resolve(prefix))) {
                for (Path f : files.filter(Files::isRegularFile).toList()) {
                    out.putNextEntry(new JarEntry(apiLocation.relativize(f).toString().replace('\\', '/')));
                    out.write(Files.readAllBytes(f));
                    out.closeEntry();
                }
            }
        } else {
            try (java.util.jar.JarFile jf = new java.util.jar.JarFile(apiLocation.toFile())) {
                for (var e : java.util.Collections.list(jf.entries())) {
                    if (!e.getName().startsWith(prefix) || e.isDirectory()) continue;
                    out.putNextEntry(new JarEntry(e.getName()));
                    out.write(jf.getInputStream(e).readAllBytes());
                    out.closeEntry();
                }
            }
        }
    }

    private static PluginInfo info(ParserRegistry r, String id) {
        return r.list().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void loads_test_plugin_jar_from_folder() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", "normal");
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
        buildJar("good.jar", "good", ".good", "normal");
        ParserRegistry r = registry();
        r.reload();

        PluginInfo bad = info(r, "jar:garbage.jar");
        assertThat(bad.enabled()).isFalse();
        assertThat(bad.loadError()).isNotBlank();
        assertThat(info(r, "good").loadError()).isNull();
        assertThat(r.pick(sample("x.good"))).isPresent();
    }

    @Test
    void registry_picks_plugin_by_supports() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", "normal");
        buildJar("beta.jar", "beta", ".bet", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("file.alp")).orElseThrow().id()).isEqualTo("alpha");
        assertThat(r.pick(sample("file.bet")).orElseThrow().id()).isEqualTo("beta");
        assertThat(r.pick(sample("file.zzz"))).isEmpty();
    }

    @Test
    void ties_are_broken_by_plugin_id() throws Exception {
        buildJar("zed.jar", "zed", ".same", "normal");
        buildJar("aaa.jar", "aaa", ".same", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("f.same")).orElseThrow().id()).isEqualTo("aaa");
    }

    @Test
    void disabled_plugin_is_not_picked() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", "normal");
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
        buildJar("alpha.jar", "alpha", ".alp", "normal");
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
        buildJar("one.jar", "dup", ".dup", "normal");
        buildJar("two.jar", "dup", ".dup", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "dup").loadError()).isNull();
        PluginInfo second = info(r, "jar:two.jar");
        assertThat(second.loadError()).contains("dup");
        assertThat(second.enabled()).isFalse();
        assertThat(r.pick(sample("f.dup"))).isPresent();
    }

    @Test
    void jar_whose_constructor_throws_is_reported() throws Exception {
        buildJar("boom.jar", "boom", ".boom", "ctor-throws");
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "jar:boom.jar").loadError()).isNotBlank();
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

        assertThat(info(r, "jar:empty.jar").loadError()).contains("META-INF/services");
    }

    @Test
    void non_jar_file_in_folder_is_ignored() throws Exception {
        Files.writeString(pluginDir.resolve("notes.txt"), "not a plugin");
        Files.createDirectory(pluginDir.resolve("sub.jar.d"));
        ParserRegistry r = registry();
        r.reload();

        assertThat(jarInfos(r)).isEmpty();
    }

    @Test
    void missing_plugin_folder_is_not_an_error() {
        ParserRegistry r = new ParserRegistry(new PluginLoader(() -> pluginDir.resolve("absent").toString()),
                List.of(nacha, tabular), stateRepo);
        r.reload();
        assertThat(jarInfos(r)).isEmpty();
    }

    @Test
    void plugin_whose_supports_throws_is_skipped() throws Exception {
        buildJar("angry.jar", "angry", ".x", "supports-throws");
        buildJar("calm.jar", "calm", ".x", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("f.x")).orElseThrow().id()).isEqualTo("calm");
    }

    @Test
    void reload_picks_up_new_jar_and_drops_removed_one_and_closes_its_loader() throws Exception {
        buildJar("alpha.jar", "alpha", ".alp", "normal");
        PluginLoader loader = new PluginLoader(() -> pluginDir.toString());
        ParserRegistry r = new ParserRegistry(loader, List.of(), stateRepo);
        r.reload();
        List<PluginLoader.LoadedJar> before = loader.snapshot();
        assertThat(before).hasSize(1);
        PluginLoader.LoadedJar alpha = before.get(0);

        buildJar("beta.jar", "beta", ".bet", "normal");
        r.reload();
        assertThat(r.pick(sample("f.bet"))).isPresent();
        assertThat(alpha.isClosed()).isFalse();
        assertThat(loader.snapshot()).contains(alpha);

        Files.delete(pluginDir.resolve("alpha.jar"));
        r.reload();
        assertThat(r.pick(sample("f.alp"))).isEmpty();
        assertThat(jarInfos(r)).extracting(PluginInfo::id).containsExactly("beta");
        assertThat(alpha.isClosed()).isTrue();
    }

    @Test
    void plugin_returned_return_entry_is_flagged() throws Exception {
        buildJar("ret.jar", "ret", ".ret", "return-entry");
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

    @Test
    void jar_plugin_for_csv_wins_over_builtin_tabular() throws Exception {
        buildJar("zz.jar", "zz-bank", ".csv", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("statement.csv")).orElseThrow().id()).isEqualTo("zz-bank");
    }

    @Test
    void disabled_jar_plugin_falls_through_to_tabular() throws Exception {
        buildJar("zz.jar", "zz-bank", ".csv", "normal");
        ParserRegistry r = registry();
        r.reload();
        r.setEnabled("zz-bank", false);

        assertThat(r.pick(sample("statement.csv")).orElseThrow().id()).isEqualTo("tabular");
    }

    @Test
    void list_shows_supported_file_types() throws Exception {
        buildJar("zz.jar", "zz-bank", ".zzb", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "zz-bank").fileTypes()).containsExactly(".zzb");
        assertThat(info(r, "nacha").fileTypes()).containsExactly(".ach", ".nacha");
        assertThat(info(r, "tabular").fileTypes()).containsExactly(".csv", ".xls", ".xlsx");
    }

    @Test
    void jar_claiming_a_builtin_id_is_a_failed_row_and_cannot_disable_the_builtin() throws Exception {
        buildJar("fake-nacha.jar", "nacha", ".fake", "normal");
        ParserRegistry r = registry();
        r.reload();

        PluginInfo failed = info(r, "jar:fake-nacha.jar");
        assertThat(failed.loadError()).contains("nacha");
        assertThat(failed.enabled()).isFalse();
        assertThat(r.list().stream().filter(i -> i.id().equals("nacha"))).hasSize(1);
        assertThat(info(r, "nacha").builtin()).isTrue();
        assertThat(info(r, "nacha").enabled()).isTrue();

        assertThatThrownBy(() -> r.setEnabled("jar:fake-nacha.jar", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("failed to load");
        assertThat(stateRepo.findAll()).isEmpty();
        assertThat(r.pick(new FileSample("x.ach", new byte[0])).orElseThrow().id()).isEqualTo("nacha");
    }

    @Test
    void plugin_id_in_the_failed_jar_namespace_is_rejected() throws Exception {
        buildJar("sneaky.jar", "jar:other.jar", ".sn", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "jar:sneaky.jar").loadError()).contains("jar:");
    }

    @Test
    void plugin_sees_only_jdk_plugin_api_slf4j_and_its_own_classes() throws Exception {
        buildJar("probe.jar", "probe", ".prb", "probe");
        ParserRegistry r = registry();
        r.reload();
        String probes = String.join(",", "org.springframework.stereotype.Component",
                "com.openreconcile.ingest.plugin.ParserRegistry", "com.openreconcile.admin.SettingsService",
                "org.apache.poi.ss.usermodel.Workbook", "com.openreconcile.plugin.api.Direction", "java.util.List",
                "javax.tools.JavaCompiler", "org.slf4j.Logger", "testlib.Greeter");

        ParseResult res = r.pick(sample("f.prb")).orElseThrow().parse(new ByteArrayInputStream(new byte[0]),
                new ParseContext(Map.of("probes", probes)));

        assertThat(res.warnings()).containsSubsequence(
                "cnf:org.springframework.stereotype.Component",
                "cnf:com.openreconcile.ingest.plugin.ParserRegistry",
                "cnf:com.openreconcile.admin.SettingsService",
                "cnf:org.apache.poi.ss.usermodel.Workbook",
                "ok:com.openreconcile.plugin.api.Direction",
                "ok:java.util.List",
                "ok:javax.tools.JavaCompiler",
                "ok:org.slf4j.Logger",
                "ok:testlib.Greeter");
    }

    @Test
    void jar_bundling_its_own_library_works() throws Exception {
        buildJar("lib.jar", "lib", ".lib", "lib");
        ParserRegistry r = registry();
        r.reload();

        ParseResult res = r.pick(sample("f.lib")).orElseThrow().parse(new ByteArrayInputStream(new byte[0]),
                ParseContext.empty());
        assertThat(res.warnings()).contains("hello x");
    }

    @Test
    void jar_bundling_its_own_plugin_api_still_resolves_the_backend_interface() throws Exception {
        buildJar("fat.jar", "fat", ".fat", "normal", true);
        ParserRegistry r = registry();
        r.reload();

        assertThat(info(r, "fat").loadError()).isNull();
        ParseResult res = r.pick(sample("f.fat")).orElseThrow().parse(new ByteArrayInputStream(new byte[0]),
                ParseContext.empty());
        assertThat(res.payments()).hasSize(1);
    }

    private static ParseResult parseWith(ParserRegistry r, String file) throws ParseException {
        return r.pick(sample(file)).orElseThrow().parse(new ByteArrayInputStream(new byte[0]), ParseContext.empty());
    }

    @Test
    void plugin_whose_supports_recurses_forever_does_not_break_pick_for_other_files() throws Exception {
        buildJar("aaa.jar", "aaa", ".x", "supports-recurse");
        buildJar("bbb.jar", "bbb", ".x", "normal");
        ParserRegistry r = registry();
        r.reload();

        assertThat(r.pick(sample("f.x")).orElseThrow().id()).isEqualTo("bbb");
        assertThat(r.pick(new FileSample("x.ach", new byte[0])).orElseThrow().id()).isEqualTo("nacha");
    }

    @Test
    void plugin_whose_supports_hangs_is_skipped_after_the_time_limit() throws Exception {
        buildJar("aaa.jar", "aaa", ".x", "supports-hang");
        buildJar("bbb.jar", "bbb", ".x", "normal");
        ParserRegistry r = registry();
        r.setSupportsTimeoutMillis(200);
        r.reload();

        long start = System.nanoTime();
        assertThat(r.pick(sample("f.x")).orElseThrow().id()).isEqualTo("bbb");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5_000);
        // a plugin that honours interruption is simply asked again, and times out again
        assertThat(r.pick(sample("g.x")).orElseThrow().id()).isEqualTo("bbb");
    }

    @Test
    void parse_that_throws_runtime_exception_comes_back_as_parse_exception_naming_the_plugin() throws Exception {
        buildJar("pr.jar", "pr-plugin", ".pr", "parse-runtime");
        ParserRegistry r = registry();
        r.reload();

        assertThatThrownBy(() -> parseWith(r, "f.pr")).isInstanceOf(ParseException.class)
                .hasMessageContaining("pr-plugin").hasMessageContaining("kaboom");
    }

    @Test
    void parse_that_throws_no_class_def_found_error_comes_back_as_parse_exception_naming_the_plugin() throws Exception {
        buildJar("pl.jar", "pl-plugin", ".pl", "parse-linkage");
        ParserRegistry r = registry();
        r.reload();

        assertThatThrownBy(() -> parseWith(r, "f.pl")).isInstanceOf(ParseException.class)
                .hasMessageContaining("pl-plugin").hasMessageContaining("NoClassDefFoundError");
    }

    @Test
    void invalid_records_are_rejected_with_plugin_id_and_index() throws Exception {
        buildJar("inv.jar", "inv-plugin", ".inv", "invalid-record");
        buildJar("neg.jar", "neg-plugin", ".neg", "negative-credit");
        ParserRegistry r = registry();
        r.reload();

        assertThatThrownBy(() -> parseWith(r, "f.inv")).isInstanceOf(ParseException.class)
                .hasMessageContaining("inv-plugin").hasMessageContaining("index 0").hasMessageContaining("amount");
        assertThatThrownBy(() -> parseWith(r, "f.neg")).isInstanceOf(ParseException.class)
                .hasMessageContaining("neg-plugin").hasMessageContaining("negative");
    }

    @Test
    void thread_context_class_loader_is_the_plugins_during_parse_and_restored_after() throws Exception {
        buildJar("probe.jar", "probe", ".prb", "probe");
        ParserRegistry r = registry();
        r.reload();
        ClassLoader sentinel = new ClassLoader(null) {};
        Thread t = Thread.currentThread();
        ClassLoader before = t.getContextClassLoader();
        t.setContextClassLoader(sentinel);
        try {
            ParseResult res = r.pick(sample("f.prb")).orElseThrow().parse(new ByteArrayInputStream(new byte[0]),
                    new ParseContext(Map.of("probes", "java.util.List")));
            assertThat(res.warnings()).contains("tccl:true");
            assertThat(t.getContextClassLoader()).isSameAs(sentinel);
        } finally {
            t.setContextClassLoader(before);
        }
    }

    @Test
    void tccl_is_restored_even_when_parse_fails() throws Exception {
        buildJar("pr.jar", "pr-plugin", ".pr", "parse-runtime");
        ParserRegistry r = registry();
        r.reload();
        ClassLoader before = Thread.currentThread().getContextClassLoader();

        assertThatThrownBy(() -> parseWith(r, "f.pr")).isInstanceOf(ParseException.class);

        assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(before);
    }

    @Test
    void results_above_the_record_cap_are_rejected() {
        FileTypePlugin big = new FileTypePlugin() {
            public String id() { return "big"; }
            public String name() { return "big"; }
            public String version() { return "1"; }
            public boolean supports(FileSample s) { return true; }
            public ParseResult parse(java.io.InputStream in, ParseContext ctx) {
                List<CustomerRecord> many = new java.util.ArrayList<>();
                for (int i = 0; i <= GuardedPlugin.MAX_RECORDS; i++) many.add(new CustomerRecord("c" + i, "n"));
                return new ParseResult(null, null, many, null);
            }
        };
        GuardedPlugin guard = new GuardedPlugin(big, "big", "big", "1", List.of(), null, () -> 1000);

        assertThatThrownBy(() -> guard.parse(new ByteArrayInputStream(new byte[0]), ParseContext.empty()))
                .isInstanceOf(ParseException.class).hasMessageContaining("big").hasMessageContaining("too many");
    }

    @Test
    void reload_during_an_in_flight_parse_does_not_break_that_parse() throws Exception {
        buildJar("blk.jar", "blk", ".blk", "block");
        PluginLoader loader = new PluginLoader(() -> pluginDir.toString());
        ParserRegistry r = new ParserRegistry(loader, List.of(nacha, tabular), stateRepo);
        r.reload();
        PluginLoader.LoadedJar blk = loader.snapshot().get(0);
        Path gate = work.resolve("gate");
        Path started = work.resolve("gate.started");
        FileTypePlugin plugin = r.pick(sample("f.blk")).orElseThrow();

        java.util.concurrent.CompletableFuture<ParseResult> parse = java.util.concurrent.CompletableFuture
                .supplyAsync(() -> {
                    try {
                        return plugin.parse(new ByteArrayInputStream(new byte[0]),
                                new ParseContext(Map.of("gate", gate.toString())));
                    } catch (ParseException e) {
                        throw new IllegalStateException(e);
                    }
                });
        for (int i = 0; i < 500 && !Files.exists(started); i++) Thread.sleep(20);
        assertThat(started).exists();

        Files.delete(pluginDir.resolve("blk.jar"));
        r.reload();
        assertThat(blk.isClosed()).as("loader must stay open while a parse is running").isFalse();

        Files.writeString(gate, "go");
        ParseResult res = parse.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(res.warnings()).contains("helper-loaded");
        assertThat(blk.isClosed()).isTrue();
        assertThatThrownBy(() -> plugin.parse(new ByteArrayInputStream(new byte[0]), ParseContext.empty()))
                .isInstanceOf(ParseException.class).hasMessageContaining("blk").hasMessageContaining("unloaded");
    }

    @Test
    void stuck_plugin_never_blocks_builtins_even_after_many_picks_and_a_reload() throws Exception {
        buildJar("spin-one.jar", "aaa", ".x", "supports-spin");
        ParserRegistry r = registry();
        r.setSupportsTimeoutMillis(200);
        r.reload();
        try {
            assertThat(r.pick(sample("first.x"))).isEmpty();
            for (int i = 0; i < 20; i++) {
                assertThat(r.pick(new FileSample("f" + i + ".ach", new byte[0])).orElseThrow().id()).isEqualTo("nacha");
                assertThat(r.pick(sample("f" + i + ".csv")).orElseThrow().id()).isEqualTo("tabular");
            }
            r.reload();
            for (int i = 0; i < 20; i++) {
                assertThat(r.pick(new FileSample("g" + i + ".ach", new byte[0])).orElseThrow().id()).isEqualTo("nacha");
                assertThat(r.pick(sample("g" + i + ".csv")).orElseThrow().id()).isEqualTo("tabular");
            }
            assertThat(threadsNamed("plugin-supports-spin-one.jar")).isEqualTo(1);
        } finally {
            releaseAll("aaa");
        }
    }

    @Test
    void concurrent_picks_create_at_most_one_stuck_thread_per_plugin() throws Exception {
        buildJar("spin-conc.jar", "aaa", ".x", "supports-spin");
        ParserRegistry r = registry();
        r.setSupportsTimeoutMillis(200);
        r.reload();
        java.util.concurrent.ExecutorService callers = java.util.concurrent.Executors.newFixedThreadPool(16);
        try {
            List<java.util.concurrent.Future<Optional<FileTypePlugin>>> results = new java.util.ArrayList<>();
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            for (int i = 0; i < 16; i++) {
                results.add(callers.submit(() -> {
                    go.await();
                    return r.pick(new FileSample("f.ach", new byte[0]));
                }));
            }
            go.countDown();
            for (var f : results) {
                assertThat(f.get(20, java.util.concurrent.TimeUnit.SECONDS).orElseThrow().id()).isEqualTo("nacha");
            }
            assertThat(threadsNamed("plugin-supports-spin-conc.jar")).isEqualTo(1);
        } finally {
            callers.shutdownNow();
            releaseAll("aaa");
        }
    }

    @Test
    void two_stuck_plugins_do_not_affect_a_good_plugin_or_the_builtins() throws Exception {
        buildJar("spin-a.jar", "aaa", ".x", "supports-spin");
        buildJar("spin-b.jar", "bbb", ".x", "supports-spin");
        buildJar("good.jar", "ccc", ".x", "normal");
        ParserRegistry r = registry();
        r.setSupportsTimeoutMillis(200);
        r.reload();
        try {
            assertThat(r.pick(sample("f.x")).orElseThrow().id()).isEqualTo("ccc");
            for (int i = 0; i < 10; i++) {
                assertThat(r.pick(sample("g.x")).orElseThrow().id()).isEqualTo("ccc");
                assertThat(r.pick(sample("g.csv")).orElseThrow().id()).isEqualTo("tabular");
            }
            assertThat(threadsNamed("plugin-supports-spin-a.jar")).isEqualTo(1);
            assertThat(threadsNamed("plugin-supports-spin-b.jar")).isEqualTo(1);
        } finally {
            releaseAll("aaa", "bbb");
        }
    }

    @Test
    void plugin_is_asked_again_once_its_stuck_call_finishes() throws Exception {
        buildJar("spin.jar", "aaa", ".x", "supports-spin");
        ParserRegistry r = registry();
        r.setSupportsTimeoutMillis(200);
        r.reload();
        try {
            assertThat(r.pick(sample("f.x"))).isEmpty();
            Files.writeString(releaseFlag("aaa"), "go");
            Optional<FileTypePlugin> picked = Optional.empty();
            for (int i = 0; i < 100 && picked.isEmpty(); i++) {
                picked = r.pick(sample("f.x"));
                if (picked.isEmpty()) Thread.sleep(50);
            }
            assertThat(picked.orElseThrow().id()).isEqualTo("aaa");
        } finally {
            releaseAll("aaa");
        }
    }

    @Test
    void removing_a_jar_with_a_stuck_call_closes_its_loader_when_the_call_finishes() throws Exception {
        buildJar("spin.jar", "aaa", ".x", "supports-spin");
        PluginLoader loader = new PluginLoader(() -> pluginDir.toString());
        ParserRegistry r = new ParserRegistry(loader, List.of(nacha, tabular), stateRepo);
        r.setSupportsTimeoutMillis(200);
        r.reload();
        PluginLoader.LoadedJar spin = loader.snapshot().get(0);
        try {
            assertThat(r.pick(sample("f.x"))).isEmpty();
            Files.delete(pluginDir.resolve("spin.jar"));
            r.reload();
            assertThat(spin.isClosed()).isFalse();
            Files.writeString(releaseFlag("aaa"), "go");
            for (int i = 0; i < 100 && !spin.isClosed(); i++) Thread.sleep(50);
            assertThat(spin.isClosed()).isTrue();
        } finally {
            releaseAll("aaa");
        }
    }

    @Test
    void misbehaving_record_becomes_a_parse_exception_naming_the_plugin() throws Exception {
        buildJar("evil.jar", "evil-plugin", ".evl", "evil-amount");
        ParserRegistry r = registry();
        r.reload();

        assertThatThrownBy(() -> parseWith(r, "f.evl")).isInstanceOf(ParseException.class)
                .hasMessageContaining("evil-plugin").hasMessageContaining("evil signum");
    }

    @Test
    void invalid_invoice_records_are_rejected() throws Exception {
        buildJar("ia.jar", "ia-plugin", ".ia", "invoice-no-amount");
        buildJar("ic.jar", "ic-plugin", ".ic", "invoice-no-currency");
        ParserRegistry r = registry();
        r.reload();

        assertThatThrownBy(() -> parseWith(r, "f.ia")).isInstanceOf(ParseException.class)
                .hasMessageContaining("ia-plugin").hasMessageContaining("invoice").hasMessageContaining("index 0")
                .hasMessageContaining("amount");
        assertThatThrownBy(() -> parseWith(r, "f.ic")).isInstanceOf(ParseException.class)
                .hasMessageContaining("ic-plugin").hasMessageContaining("invoice").hasMessageContaining("currency");
    }
}
