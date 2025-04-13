package com.openreconcile.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.ingest.UploadStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class ReviewImageTest extends ReviewTestBase {
    @Autowired MockMvc mvc;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;
    @Autowired UploadStore uploads;
    @Value("${app.storage.dir}") String storageDir;

    private MockHttpSession session;

    @BeforeEach
    void login() throws Exception {
        userRepo.deleteAll();
        users.create("rev", "pw-rev", Role.REVIEWER);
        session = new MockHttpSession();
        mvc.perform(post("/api/login").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"rev\",\"password\":\"pw-rev\"}")).andExpect(status().isOk());
    }

    private static byte[] pdf(int pages, PDRectangle size) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) doc.addPage(new PDPage(size));
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] png(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        }
    }

    /** An import file whose bytes are stored like an upload, and a check payment read from it. */
    private long checkPayment(byte[] bytes, int page) throws Exception {
        String sha = (java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID()).replace("-", "").substring(0, 64);
        long file = jdbc.queryForObject("INSERT INTO import_file(name, original_name, sha256, kind, status)"
                + " VALUES ('c', 'c', ?, 'CHECK', 'DONE') RETURNING id", Long.class, sha);
        Path stored = uploads.save(file, sha, bytes);
        jdbc.update("UPDATE import_file SET stored_path = ? WHERE id = ?", stored.toString(), file);
        return jdbc.queryForObject("INSERT INTO payment(source, amount, currency, date, status, return_entry, proposable,"
                + " source_page, import_file_id) VALUES ('CHECK_OCR', 10, 'INR', ?, 'NEW', false, true, ?, ?) RETURNING id",
                Long.class, DAY, page, file);
    }

    @Test
    void a_pdf_page_is_rendered_as_png() throws Exception {
        long p = checkPayment(pdf(3, new PDRectangle(432, 192)), 2);
        byte[] body = mvc.perform(get("/api/review/payments/" + p + "/image").session(session))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(body));
        assertThat(img).isNotNull();
        assertThat(img.getWidth()).isBetween(899, 900);   // 432 pt at 150 dpi
        assertThat(img.getHeight()).isBetween(399, 400);
        assertThat(body[1]).isEqualTo((byte) 'P');
        mvc.perform(get("/api/review/payments/" + p).session(session))
                .andExpect(jsonPath("$.imageUrl").value("/api/review/payments/" + p + "/image"));
    }

    @Test
    void an_image_upload_is_re_encoded_as_png() throws Exception {
        long p = checkPayment(png(40, 20), 1);
        byte[] body = mvc.perform(get("/api/review/payments/" + p + "/image").session(session))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "image/png"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(ImageIO.read(new ByteArrayInputStream(body)).getWidth()).isEqualTo(40);
    }

    @Test
    void a_purged_or_missing_upload_is_a_404_without_a_path() throws Exception {
        long p = checkPayment(png(10, 10), 1);
        String stored = jdbc.queryForObject("SELECT stored_path FROM import_file", String.class);
        jdbc.update("UPDATE import_file SET stored_path = NULL");
        mvc.perform(get("/api/review/payments/" + p + "/image").session(session)).andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString(storageDir))));
        jdbc.update("UPDATE import_file SET stored_path = ?", stored);
        Files.delete(Path.of(stored));
        String body = mvc.perform(get("/api/review/payments/" + p + "/image").session(session)).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(storageDir).doesNotContain(".bin").doesNotContain("/");
    }

    @Test
    void payments_without_a_check_image_and_bad_pages_are_404() throws Exception {
        long statement = payment("10.00", "INR", "x");
        mvc.perform(get("/api/review/payments/" + statement + "/image").session(session)).andExpect(status().isNotFound());
        long beyond = checkPayment(pdf(1, PDRectangle.LETTER), 5);
        mvc.perform(get("/api/review/payments/" + beyond + "/image").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/review/payments/424242/image").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/review/payments/x/image").session(session)).andExpect(status().isBadRequest());
    }

    @Test
    void an_oversized_page_and_garbage_bytes_are_refused_safely() throws Exception {
        long huge = checkPayment(pdf(1, new PDRectangle(14400, 14400)), 1);   // 200 inches square
        mvc.perform(get("/api/review/payments/" + huge + "/image").session(session)).andExpect(status().isNotFound());
        long junk = checkPayment("this is not an image".getBytes(), 1);
        mvc.perform(get("/api/review/payments/" + junk + "/image").session(session)).andExpect(status().isNotFound());
    }

    @Test
    void the_image_needs_a_login() throws Exception {
        long p = checkPayment(png(10, 10), 1);
        mvc.perform(get("/api/review/payments/" + p + "/image")).andExpect(status().isUnauthorized());
    }

    @Test
    void the_path_comes_only_from_the_database_record() throws Exception {
        long p = checkPayment(png(10, 10), 1);
        jdbc.update("UPDATE import_file SET stored_path = '/etc/passwd'");
        mvc.perform(get("/api/review/payments/" + p + "/image").session(session)).andExpect(status().isNotFound());
        mvc.perform(get("/api/review/payments/" + p + "/image/../../../../etc/passwd").session(session)).andExpect(status().is4xxClientError());
    }

    @Test
    void the_viewer_refuses_pages_above_25_megapixels_that_the_import_still_accepts() throws Exception {
        long bigPdf = checkPayment(pdf(1, new PDRectangle(2400, 3360)), 1);   // 5000 x 7000 px at 150 dpi = 35 MP
        mvc.perform(get("/api/review/payments/" + bigPdf + "/image").session(session)).andExpect(status().isNotFound());
        BufferedImage gray = new BufferedImage(6000, 5000, BufferedImage.TYPE_BYTE_GRAY);   // 30 MP
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(gray, "png", out);
        long bigPng = checkPayment(out.toByteArray(), 1);
        mvc.perform(get("/api/review/payments/" + bigPng + "/image").session(session)).andExpect(status().isNotFound());
        long ok = checkPayment(pdf(1, new PDRectangle(1200, 1200)), 1);   // 2500 x 2500 px
        mvc.perform(get("/api/review/payments/" + ok + "/image").session(session)).andExpect(status().isOk());
    }
}
