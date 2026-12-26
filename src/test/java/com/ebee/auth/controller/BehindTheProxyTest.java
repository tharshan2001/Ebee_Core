package com.ebee.auth.controller;

import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** nginx ends HTTPS, so the app must take its word for it: real server, real headers. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BehindTheProxyTest extends RealDatabaseTest {

    @Autowired private TestRestTemplate http;

    private HttpHeaders answerTo(String scheme) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Forwarded-Proto", scheme);
        headers.set("X-Forwarded-For", "203.0.113.9");
        headers.set("X-Real-IP", "203.0.113.9");
        return http.exchange("/api/shop/auth/sign-out", HttpMethod.POST, new HttpEntity<>(headers), String.class).getHeaders();
    }

    @Test
    void overHttpsCookiesAreSecureAndTheBrowserIsToldToInsist() {
        HttpHeaders answer = answerTo("https");

        assertThat(answer.getFirst(HttpHeaders.SET_COOKIE)).contains("Secure").contains("HttpOnly");
        assertThat(answer.getFirst("Strict-Transport-Security")).contains("max-age=31536000");
    }

    @Test
    void overPlainHttpNeitherIsSent() {
        HttpHeaders answer = answerTo("http");

        assertThat(answer.getFirst(HttpHeaders.SET_COOKIE)).doesNotContain("Secure");
        assertThat(answer.getFirst("Strict-Transport-Security")).isNull();
    }
}
