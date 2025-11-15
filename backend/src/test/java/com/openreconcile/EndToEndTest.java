package com.openreconcile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserService;
import com.openreconcile.ingest.InboundFolderWatcher;
import com.openreconcile.matching.MatchRunSummary;
import com.openreconcile.matching.MatchingJob;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The whole product in one pass: master data and bank files arrive through the inbound folder, matching proposes,
 * a reviewer approves over HTTP, the export lands in the outbound folder. PostgreSQL and the folders are real.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EndToEndTest extends AbstractPostgresTest {
    private static final String PW = "a-long-test-password";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired SettingsService settings;
    @Autowired UserService users;
    @Autowired InboundFolderWatcher watcher;
    @Autowired MatchingJob matching;
    @TempDir Path tmp;

    private final ObjectMapper json = new ObjectMapper();
    private Path inbound;
    private Path outbound;

    @BeforeEach
    void setUp() {
        clean();
        inbound = tmp.resolve("inbound");
        outbound = tmp.resolve("outbound");
        settings.apply(Map.of(SettingKey.INBOUND_PATH.name(), inbound.toString(),
                SettingKey.OUTBOUND_PATH.name(), outbound.toString(),
                SettingKey.ENABLED_CURRENCIES.name(), "INR,USD",
                SettingKey.DEFAULT_CURRENCY.name(), "USD",
                SettingKey.AMOUNT_TOLERANCE.name(), "0.00"), "test");
    }

    @AfterEach
    void tearDown() {
        clean();
        settings.apply(Map.of(SettingKey.INBOUND_PATH.name(), SettingKey.INBOUND_PATH.defaultValue(),
                SettingKey.OUTBOUND_PATH.name(), SettingKey.OUTBOUND_PATH.defaultValue(),
                SettingKey.DEFAULT_CURRENCY.name(), SettingKey.DEFAULT_CURRENCY.defaultValue(),
                SettingKey.ENABLED_CURRENCIES.name(), SettingKey.ENABLED_CURRENCIES.defaultValue()), "test");
    }

    private void clean() {
        jdbc.update("DELETE FROM export_batch_payment");
        jdbc.update("DELETE FROM export_batch");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("UPDATE import_file SET input_profile_id = NULL");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM input_profile");
        jdbc.update("DELETE FROM output_profile WHERE name <> 'Default CSV'");
        jdbc.update("DELETE FROM audit_log");
        jdbc.update("DELETE FROM app_user");
    }

    @Test
    void end_to_end_us_and_indian_sample_files() throws Exception {
        users.create("admin", PW, Role.ADMIN);
        users.create("rita", PW, Role.REVIEWER);
        MockHttpSession admin = login("admin");

        // Setup through the admin API: three input profiles and one output profile.
        createInputProfile(admin, "Customers", "CUSTOMERS", "yyyy-MM-dd",
                Map.of("CUSTOMER_REF", "Customer Code", "CUSTOMER_NAME", "Customer Name"));
        createInputProfile(admin, "Invoices", "INVOICES", "yyyy-MM-dd",
                Map.of("INVOICE_NO", "Invoice No", "CUSTOMER_REF", "Customer Code", "AMOUNT", "Amount",
                        "CURRENCY", "Currency", "DATE", "Invoice Date", "DUE_DATE", "Due Date"));
        createInputProfile(admin, "India Bank", "BANK_STATEMENT", "dd/MM/yyyy",
                Map.of("DATE", "Txn Date", "NARRATION", "Narration", "PAYER", "Narration", "UTR", "UTR",
                        "CHEQUE_NO", "Cheque No", "AMOUNT", "Amount", "CURRENCY", "Currency"));
        long outputProfile = createOutputProfile(admin);

        // Step 1: customers and invoices arrive in their profile folders.
        drop("Customers", "customers.csv", sample("customers.csv"));
        drop("Invoices", "invoices.csv", sample("invoices.csv"));
        scanInbound();
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM invoice")).isEqualTo(6);

        // Step 2: the US ACH file and the Indian statement arrive.
        drop(null, "sample.ach", sample("sample.ach"));
        drop("India Bank", "in-bank-statement.csv", sample("in-bank-statement.csv"));
        scanInbound();
        assertThat(inbound.resolve("processed/sample.ach")).exists();
        assertThat(inbound.resolve("processed/in-bank-statement.csv")).exists();
        runMatching();

        // Every credit has a proposal and the cases fit the data.
        assertThat(caseOf("ACME SUPPLIES LLC")).isEqualTo("EXACT");
        assertThat(caseOf("SAMPLE TOOLS INC")).isEqualTo("SPLIT");
        // The third ACH entry is a debit (transaction code 27): it is stored but never proposed.
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE payer = 'EXAMPLE POWER CO'", String.class)).isEqualTo("UNMATCHED");
        long mehta = paymentId("UTR", "SAMPLEBK0001234567");
        assertThat(jdbc.queryForObject("SELECT amount FROM payment WHERE id = ?", BigDecimal.class, mehta))
                .isEqualByComparingTo("125000.50");
        assertThat(jdbc.queryForObject("SELECT currency FROM payment WHERE id = ?", String.class, mehta)).isEqualTo("INR");
        assertThat(statusOf(mehta)).isEqualTo("PROPOSED");
        long kaveri = paymentId("UTR", "SAMPLEBK0009876543");
        assertThat(jdbc.queryForObject("SELECT amount FROM payment WHERE id = ?", BigDecimal.class, kaveri))
                .isEqualByComparingTo("4567890.25");
        assertThat(statusOf(kaveri)).isEqualTo("PROPOSED");

        // Step 3: a reviewer approves over HTTP. A reviewer cannot reach the admin area.
        MockHttpSession reviewer = login("rita");
        assertThat(code(call(get("/api/admin/users"), reviewer))).isEqualTo(403);
        assertThat(code(call(get("/api/admin/input-profiles"), reviewer))).isEqualTo(403);

        JsonNode queue = body(call(get("/api/review/queue?status=PROPOSED&size=50"), reviewer));
        List<Long> proposed = new ArrayList<>();
        queue.get("content").forEach(r -> proposed.add(r.get("id").asLong()));
        assertThat(proposed).contains(mehta, kaveri).hasSize(4);
        for (long id : proposed) {
            JsonNode detail = body(call(get("/api/review/payments/" + id), reviewer));
            Map<String, Object> approve = Map.of("version", detail.get("version").asLong(),
                    "confirmOverpayment", true, "confirmUnderpayment", true);
            MvcResult r = call(post("/api/review/payments/" + id + "/approve").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(approve)), reviewer);
            assertThat(r.getResponse().getStatus()).as("approve %d: %s", id, r.getResponse().getContentAsString()).isEqualTo(200);
            assertThat(body(r).get("status").asText()).isEqualTo("APPROVED");
        }

        // A stale version is refused.
        assertThat(code(call(post("/api/review/payments/" + mehta + "/approve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}"), reviewer))).isEqualTo(409);

        // Step 4: export through the API and read the file.
        MvcResult exported = call(post("/api/export").contentType(MediaType.APPLICATION_JSON)
                .content("{\"outputProfileId\":" + outputProfile + "}"), reviewer);
        assertThat(exported.getResponse().getStatus()).isEqualTo(200);
        JsonNode summary = body(exported);
        assertThat(summary.get("rows").asInt()).isEqualTo(5);
        assertThat(summary.get("payments").asInt()).isEqualTo(proposed.size());
        List<Path> files = outboundFiles();
        assertThat(files).hasSize(1);
        assertThat(files.get(0).getFileName().toString()).isEqualTo(summary.get("fileName").asText());

        List<String> lines = Files.readAllLines(files.get(0), StandardCharsets.UTF_8);
        assertThat(lines.get(0)).isEqualTo("Payer,Invoice,Applied,Currency");
        List<String> rows = lines.subList(1, lines.size());
        assertThat(rows).containsExactlyInAnyOrder(
                "ACME SUPPLIES LLC,INV-2024-0042,1250.00,USD",
                "SAMPLE TOOLS INC,INV-2024-0043,300.00,USD",
                "SAMPLE TOOLS INC,INV-2024-0044,200.00,USD",
                "\"NEFT-SAMPLEBK0001234567-MEHTA TRADERS, PUNE\",INV-IN-1001,125000.50,INR",
                "RTGS-SAMPLEBK0009876543-KAVERI FOODS,INV-IN-2001,4567890.25,INR");

        // State after the export.
        assertThat(statusOf(mehta)).isEqualTo("EXPORTED");
        assertThat(statusOf(kaveri)).isEqualTo("EXPORTED");
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'APPROVED'")).isZero();
        assertThat(remaining("INV-2024-0042")).isEqualByComparingTo("0");
        assertThat(remaining("INV-2024-0044")).isEqualByComparingTo("0");
        assertThat(remaining("INV-IN-1001")).isEqualByComparingTo("0");
        assertThat(remaining("INV-IN-2001")).isEqualByComparingTo("0");
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'REVIEW_APPROVE' AND user_name = 'rita'"))
                .isEqualTo(proposed.size());
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'EXPORT' AND user_name = 'rita'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'IMPORT_SUBMITTED'")).isEqualTo(4);

        // A second export has nothing to write and creates no file.
        MvcResult second = call(post("/api/export").contentType(MediaType.APPLICATION_JSON)
                .content("{\"outputProfileId\":" + outputProfile + "}"), reviewer);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(second).get("rows").asInt()).isZero();
        assertThat(outboundFiles()).hasSize(1);
    }

    // ---- helpers

    private static byte[] sample(String name) throws IOException {
        return Files.readAllBytes(Path.of("..", "sample-data", name));
    }

    private void drop(String folder, String name, byte[] content) throws IOException {
        Path dir = folder == null ? inbound : inbound.resolve(folder);
        Files.createDirectories(dir);
        Path p = dir.resolve(name);
        Files.write(p, content);
        Files.setLastModifiedTime(p, FileTime.from(Instant.now().minusSeconds(30)));
    }

    /** The first sighting only remembers a file, the second one imports it. */
    private void scanInbound() {
        watcher.cycle();
        watcher.cycle();
    }

    /** Runs the matching job, waiting if the import triggered run holds the lock. */
    private void runMatching() throws InterruptedException {
        long stop = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < stop) {
            MatchRunSummary s = matching.run();
            if (!s.refused()) return;
            Thread.sleep(100);
        }
        throw new AssertionError("matching did not run within 60 seconds");
    }

    private MockHttpSession login(String user) throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", user, "password", PW)))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        return s;
    }

    private MvcResult call(MockHttpServletRequestBuilder b, MockHttpSession s) throws Exception {
        return mvc.perform(b.session(s).header("X-Requested-With", "XMLHttpRequest")).andReturn();
    }

    private static int code(MvcResult r) {
        return r.getResponse().getStatus();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private void createInputProfile(MockHttpSession admin, String name, String kind, String dateFormat,
                                    Map<String, String> columns) throws Exception {
        Map<String, Object> b = Map.of("name", name, "kind", kind, "format", "CSV", "delimiter", ",", "hasHeader", true,
                "dateFormat", dateFormat, "columnMap", columns);
        MvcResult r = call(post("/api/admin/input-profiles").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(b)), admin);
        assertThat(code(r)).as(r.getResponse().getContentAsString()).isEqualTo(201);
    }

    private long createOutputProfile(MockHttpSession admin) throws Exception {
        Map<String, Object> b = Map.of("name", "Allocation file", "format", "CSV", "delimiter", ",", "header", true,
                "dateFormat", "yyyy-MM-dd", "encoding", "UTF-8",
                "columns", List.of(Map.of("field", "PAYER", "label", "Payer"),
                        Map.of("field", "INVOICE_NO", "label", "Invoice"),
                        Map.of("field", "APPLIED_AMOUNT", "label", "Applied"),
                        Map.of("field", "CURRENCY", "label", "Currency")));
        MvcResult r = call(post("/api/admin/output-profiles").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(b)), admin);
        assertThat(code(r)).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return body(r).get("id").asLong();
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private long paymentId(String column, String value) {
        return jdbc.queryForObject("SELECT id FROM payment WHERE " + column.toLowerCase() + " = ?", Long.class, value);
    }

    private String statusOf(long paymentId) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, paymentId);
    }

    private BigDecimal remaining(String invoiceNumber) {
        return jdbc.queryForObject("SELECT remaining FROM invoice WHERE number = ?", BigDecimal.class, invoiceNumber);
    }

    /** The match case of the proposal of the payment whose payer matches. */
    private String caseOf(String payer) {
        return jdbc.queryForObject("SELECT pr.match_case FROM proposal pr JOIN allocation a ON a.proposal_id = pr.id"
                + " JOIN payment p ON p.id = a.payment_id WHERE p.payer = ? LIMIT 1", String.class, payer);
    }

    private List<Path> outboundFiles() throws IOException {
        if (!Files.isDirectory(outbound)) return List.of();
        try (Stream<Path> s = Files.list(outbound)) {
            return s.filter(p -> !p.getFileName().toString().startsWith(".")).sorted().toList();
        }
    }
}
