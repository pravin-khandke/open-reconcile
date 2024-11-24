package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.auth.Role;
import com.openreconcile.auth.UserRepository;
import com.openreconcile.auth.UserService;
import com.openreconcile.domain.ImportFileRepository;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Real HTTP, because MockMvc does not enforce the multipart size limit. The limit is lowered here. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.servlet.multipart.max-file-size=100KB", "spring.servlet.multipart.max-request-size=100KB"})
class ImportUploadLimitTest extends IngestTestBase {
    @LocalServerPort int port;
    @Autowired UserService users;
    @Autowired UserRepository userRepo;
    @Autowired ImportFileRepository files;

    @BeforeEach
    void user() {
        userRepo.deleteAll();
        users.create("big", "pw-big", Role.ADMIN);
    }

    @Test
    void oversized_upload_is_413_with_a_json_error_not_500() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"big\",\"password\":\"pw-big\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        String cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];

        String boundary = "----testboundary";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"big.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(new byte[600 * 1024]);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> res = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/imports"))
                .header("Cookie", cookie).header("X-Requested-With", "XMLHttpRequest")
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(413);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).contains("application/json");
        assertThat(res.body()).contains("\"error\"").contains("too large");
        assertThat(files.count()).isZero();
    }
}
