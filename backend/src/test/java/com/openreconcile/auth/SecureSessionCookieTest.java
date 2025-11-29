package com.openreconcile.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.AbstractPostgresTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "SESSION_COOKIE_SECURE=true")
class SecureSessionCookieTest extends AbstractPostgresTest {

    @Autowired TestRestTemplate rest;
    @Autowired UserService users;
    @Autowired UserRepository repo;

    @Test
    void session_cookie_is_secure_when_configured() {
        repo.deleteAll();
        users.create("cookie-user", "pw-cookie", Role.REVIEWER);
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> r = rest.postForEntity(
                "/api/login",
                new HttpEntity<>("{\"username\":\"cookie-user\",\"password\":\"pw-cookie\"}", h),
                String.class);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        String cookie = r.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Lax");
        assertThat(cookie).contains("Secure");
    }
}
