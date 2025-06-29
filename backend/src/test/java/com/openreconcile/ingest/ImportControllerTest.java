package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.domain.ImportFileRepository;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class ImportControllerTest extends IngestTestBase {
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;
    @Autowired ImportFileRepository files;
    @Autowired ObjectMapper json;

    private MockHttpSession admin;
    private MockHttpSession reviewer;

    @BeforeEach
    void logins() throws Exception {
        userRepo.deleteAll();
        users.create("boss", "pw-boss", Role.ADMIN);
        users.create("rev", "pw-rev", Role.REVIEWER);
        admin = login("boss", "pw-boss");
        reviewer = login("rev", "pw-rev");
    }

    private MockHttpSession login(String user, String pass) throws Exception {
        MockHttpSession s = new MockHttpSession();
        mvc.perform(post("/api/login").session(s).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}")).andExpect(status().isOk());
        return s;
    }

    private MockMultipartHttpServletRequestBuilder upload(String name, byte[] content, MockHttpSession s, boolean header) {
        var b = multipart("/api/imports").file(new MockMultipartFile("file", name, "application/octet-stream", content));
        if (s != null) b.session(s);
        if (header) b.header("X-Requested-With", "XMLHttpRequest");
        return b;
    }

    private void awaitFinished(long id) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < end) {
            String st = files.findById(id).orElseThrow().getStatus();
            if (!st.equals("QUEUED") && !st.equals("RUNNING")) return;
            Thread.sleep(25);
        }
        throw new AssertionError("import " + id + " did not finish");
    }

    private long idOf(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void upload_returns_immediately_with_queued_status() throws Exception {
        MvcResult r = mvc.perform(upload("sample.ach", ImportServiceTest.sample("sample.ach"), admin, true)
                        .param("currency", "USD"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.originalName").value("sample.ach"))
                .andExpect(jsonPath("$.sha256").isString())
                .andExpect(jsonPath("$.storedPath").doesNotExist())
                .andReturn();
        awaitFinished(idOf(r));
        mvc.perform(get("/api/imports/" + idOf(r)).session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DONE"))
                .andExpect(jsonPath("$.rowsImported").isNumber());
    }

    @Test
    void second_identical_upload_answers_duplicate() throws Exception {
        MvcResult first = mvc.perform(upload("a.ach", ImportServiceTest.sample("sample.ach"), admin, true)
                .param("currency", "USD")).andExpect(status().isAccepted()).andReturn();
        awaitFinished(idOf(first));
        mvc.perform(upload("b.ach", ImportServiceTest.sample("sample.ach"), admin, true).param("currency", "USD"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("DUPLICATE"))
                .andExpect(jsonPath("$.duplicateOf").value(idOf(first)));
    }

    @Test
    void a_page_or_size_that_is_not_a_number_is_400() throws Exception {
        mvc.perform(get("/api/imports?page=abc").session(admin)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isString());
        mvc.perform(get("/api/imports?size=1.5").session(admin)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/imports?size=5").session(admin)).andExpect(status().isOk());
    }

    @Test
    void missing_x_requested_with_header_is_403() throws Exception {
        mvc.perform(upload("sample.ach", ImportServiceTest.sample("sample.ach"), admin, false))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").isString());
        assertThat(files.count()).isZero();
    }

    @Test
    void encoded_and_odd_paths_never_skip_the_header_check() throws Exception {
        byte[] ach = ImportServiceTest.sample("sample.ach");
        for (String path : new String[] {"/api/%69mports", "/api/%49mports", "/api/imports/", "/api//imports",
                "/api/imports;x=1", "/API/imports", "/api/./imports", "/api/%2e/imports"}) {
            var b = multipart(java.net.URI.create(path)).file(new MockMultipartFile("file", "s.ach", "application/octet-stream", ach))
                    .session(admin);
            int st = mvc.perform(b).andReturn().getResponse().getStatus();
            assertThat(st).as(path).isNotEqualTo(202);
            assertThat(st).as(path).isLessThan(500);
        }
        assertThat(files.count()).isZero();
        // With the header the encoded form behaves like the plain path.
        mvc.perform(multipart(java.net.URI.create("/api/%69mports"))
                        .file(new MockMultipartFile("file", "s.ach", "application/octet-stream", ach)).session(admin)
                        .header("X-Requested-With", "XMLHttpRequest").param("currency", "USD"))
                .andExpect(status().isAccepted());
    }

    @Test
    void header_value_must_be_xmlhttprequest() throws Exception {
        byte[] ach = ImportServiceTest.sample("sample.ach");
        for (String v : new String[] {"fetch", "", "XMLHttpRequest2", "true"}) {
            mvc.perform(upload("s.ach", ach, admin, false).header("X-Requested-With", v))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(upload("s.ach", ach, admin, false).header("X-Requested-With", "xmlhttprequest").param("currency", "USD"))
                .andExpect(status().isAccepted());
    }

    @Test
    void non_multipart_content_type_is_415_even_with_the_header() throws Exception {
        mvc.perform(post("/api/imports").session(admin).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.TEXT_PLAIN).content("hello"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.error").isString());
        mvc.perform(post("/api/imports").session(admin).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void reviewer_can_upload_and_list_but_anonymous_gets_401() throws Exception {
        MvcResult r = mvc.perform(upload("sample.ach", ImportServiceTest.sample("sample.ach"), reviewer, true)
                .param("currency", "USD")).andExpect(status().isAccepted()).andReturn();
        awaitFinished(idOf(r));
        mvc.perform(get("/api/imports").session(reviewer)).andExpect(status().isOk());
        mvc.perform(upload("sample.ach", ImportServiceTest.sample("sample.ach"), null, true))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/imports")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/imports/1")).andExpect(status().isUnauthorized());
        // Without the header, anonymous still gets 401 (not a hint about the header rule).
        mvc.perform(upload("sample.ach", ImportServiceTest.sample("sample.ach"), null, false))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void empty_file_missing_part_blank_name_unknown_profile_and_bad_currency_are_400() throws Exception {
        mvc.perform(upload("empty.csv", new byte[0], admin, true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("the file is empty"));
        mvc.perform(multipart("/api/imports").session(admin).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").isString());
        mvc.perform(multipart("/api/imports").file(new MockMultipartFile("file", "", "text/plain", "abc".getBytes()))
                        .session(admin).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isBadRequest());
        mvc.perform(upload("x.csv", "abc".getBytes(), admin, true).param("inputProfileId", "999999"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unknown input profile 999999"));
        mvc.perform(upload("x.csv", "abc".getBytes(), admin, true).param("currency", "dollars"))
                .andExpect(status().isBadRequest());
        assertThat(files.count()).isZero();
    }

    @Test
    void list_is_paged_newest_first_and_unknown_id_is_404() throws Exception {
        for (int i = 0; i < 3; i++) {
            MvcResult r = mvc.perform(upload("f" + i + ".bin", ("content " + i).getBytes(), admin, true))
                    .andExpect(status().isAccepted()).andReturn();
            awaitFinished(idOf(r));
        }
        mvc.perform(get("/api/imports").param("size", "2").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].originalName").value("f2.bin"))
                .andExpect(jsonPath("$.content[1].originalName").value("f1.bin"))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(get("/api/imports").param("size", "2").param("page", "1").session(admin))
                .andExpect(jsonPath("$.content[0].originalName").value("f0.bin"))
                .andExpect(jsonPath("$.content[0].status").value("FAILED"))
                .andExpect(jsonPath("$.content[0].message").value("no plugin supports this file"));
        mvc.perform(get("/api/imports/99999999").session(admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").isString());
    }
}
