package com.example.todo.domain.user;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SignupIntegrationTest {
    private static final String EMAIL = "owner@example.com";
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        // HTTP requests commit on the server thread, outside the test transaction.
        jdbc.update("DELETE FROM users WHERE email = ?", EMAIL);
    }

    @Test
    void signupReturnsPublicFieldsAndStoresOnlyBcryptHash() {
        String password = "가".repeat(24);
        var response = signup(" Owner@Example.COM ", password, " 홍길동 ");
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        JsonNode body = response.getBody();
        assertThat(body.size()).isEqualTo(3);
        assertThat(body.path("email").asText()).isEqualTo(EMAIL);
        assertThat(body.path("name").asText()).isEqualTo("홍길동");
        var row = jdbc.queryForMap("SELECT subject, password_hash FROM users WHERE email = ?", EMAIL);
        assertThat(UUID.fromString(body.path("id").asText()).toString()).isEqualTo(row.get("subject"));
        String hash = (String) row.get("password_hash");
        assertThat(hash).isNotEqualTo(password);
        assertThat(new BCryptPasswordEncoder().matches(password, hash)).isTrue();
        assertThat(body.toString()).doesNotContain(password, hash);
    }

    @Test
    void duplicateEmailKeepsOriginalAccount() {
        assertThat(signup(EMAIL, "original!", "first").getStatusCode().value()).isEqualTo(201);
        var original = jdbc.queryForMap("SELECT * FROM users WHERE email = ?", EMAIL);
        var duplicate = signup(" OWNER@example.com ", "different!", "second");
        assertThat(duplicate.getStatusCode().value()).isEqualTo(409);
        assertThat(duplicate.getBody().path("code").asText()).isEqualTo("EMAIL_ALREADY_EXISTS");
        assertThat(duplicate.getBody().toString()).doesNotContain("different!", "SQLITE");
        assertThat(jdbc.queryForMap("SELECT * FROM users WHERE email = ?", EMAIL).equals(original)).isTrue();
    }

    @Test
    void simultaneousSignupsCreateOnlyOneAccount() throws Exception {
        var start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return signup(EMAIL, "parallel-one!", "first").getStatusCode().value();
            });
            var second = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return signup(" OWNER@example.com ", "parallel-two!", "second").getStatusCode().value();
            });
            assertThat(java.util.List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isOne();
    }

    static Stream<String> invalidPasswords() {
        return Stream.of("short", "        ", "가".repeat(24) + "a", "a".repeat(73), "😀".repeat(4));
    }

    @ParameterizedTest(name = "비밀번호 정책 위반 사례 {index}")
    @MethodSource("invalidPasswords")
    void invalidPasswordIsRejectedBeforeStorage(String password) {
        var result = signup(EMAIL, password, "owner");
        assertInvalid(result, "password");
        assertThat(result.getBody().toString()).doesNotContain(password);
    }

    @Test
    void invalidEmail() {
        assertInvalid(signup("not-an-email", "password!", "owner"), "email");
    }

    @Test
    void blankName() {
        assertInvalid(signup(EMAIL, "password!", "  "), "name");
    }

    @Test
    void tooLongName() {
        assertInvalid(signup(EMAIL, "password!", "가".repeat(51)), "name");
    }

    @Test
    void missingFields() {
        var result = http.postForEntity("/users/signup", Map.of(), JsonNode.class);
        assertInvalid(result, "email");
        assertThat(result.getBody().path("errors").size()).isEqualTo(3);
    }

    private void assertInvalid(ResponseEntity<JsonNode> response, String field) {
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().at("/errors/0/field").asText()).isEqualTo(field);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isZero();
    }

    private ResponseEntity<JsonNode> signup(String email, String password, String name) {
        return http.postForEntity("/users/signup",
                Map.of("email", email, "password", password, "name", name), JsonNode.class);
    }
}
