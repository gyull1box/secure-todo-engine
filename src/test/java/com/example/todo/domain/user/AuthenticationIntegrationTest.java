package com.example.todo.domain.user;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.ActiveProfiles;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthenticationIntegrationTest {
    private static final String EMAIL = "auth@example.com";
    private static final String OTHER = "other-auth@example.com";
    private static final String PASSWORD = " AuthSecret! ";
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @LocalServerPort int port;
    private TestRestTemplate http;

    @BeforeEach
    void setup() {
        http = new TestRestTemplate(new RestTemplateBuilder().rootUri("http://localhost:" + port)
                .requestFactory(JdkClientHttpRequestFactory.class));
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM todos WHERE user_id IN (SELECT id FROM users WHERE email IN (?, ?))", EMAIL, OTHER);
        jdbc.update("DELETE FROM users WHERE email IN (?, ?)", EMAIL, OTHER);
    }

    @Test
    void signupLoginAndGetMyProfile() {
        JsonNode profile = signup();
        String token = loginToken();
        Jwt jwt = decoder.decode(token);
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("HS256");
        assertThat(jwt.getSubject()).isEqualTo(profile.get("id").asText());
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("sub", "iat", "exp");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofHours(1));

        var me = me("Bearer " + token);
        assertThat(me.getStatusCode().value()).isEqualTo(200);
        assertThat(me.getBody()).isEqualTo(profile);
        assertThat(me.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertUnauthorized(me(null));
    }

    @Test
    void tokenRequired() {
        assertUnauthorized(me(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/users/login", "/users/signup", "/login", "/logout", "/todos"})
    void anonymousGetIsProtected(String path) {
        assertUnauthorized(http.getForEntity(path, JsonNode.class));
    }

    @Test
    void unknownAccountAndWrongPasswordReturnSameError() {
        signup();
        var wrong = login(EMAIL, PASSWORD.strip());
        var missing = login("unknown@example.com", PASSWORD);
        for (var response : java.util.List.of(wrong, missing)) {
            assertThat(response.getStatusCode().value()).isEqualTo(401);
            assertThat(response.getBody().path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
            assertThat(response.getBody().path("message").asText()).isEqualTo("이메일 또는 비밀번호가 올바르지 않습니다.");
            assertThat(response.getBody().size()).isEqualTo(3);
        }
        assertThat(wrong.getBody()).isEqualTo(missing.getBody());
    }

    @Test
    void rejectsOversizedPassword() {
        String limit = "가".repeat(24);
        var signup = http.postForEntity("/users/signup",
                Map.of("email", EMAIL, "password", limit, "name", "회원"), JsonNode.class);
        assertThat(signup.getStatusCode().value()).isEqualTo(201);
        assertThat(login(EMAIL, limit).getStatusCode().value()).isEqualTo(200);
        var result = login(EMAIL, limit + "a");
        assertThat(result.getStatusCode().value()).isEqualTo(401);
        assertThat(result.getBody().path("code").asText()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void validatesLoginFields() {
        assertThat(login("invalid", "").getStatusCode().value()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Basic abc", "Bearer malformed", "Bearer a.b.c"})
    void invalidAuthorizationHeader(String header) {
        assertUnauthorized(me(header));
    }

    @Test
    void rejectsChangedSignature() {
        signup();
        String token = loginToken();
        int index = token.lastIndexOf('.') + 1;
        String changed = token.substring(0, index) + (token.charAt(index) == 'a' ? 'b' : 'a') + token.substring(index + 1);
        assertUnauthorized(me("Bearer " + changed));
    }

    @Test
    void rejectsExpiredToken() {
        var claims = JwtClaimsSet.builder().subject(signup().get("id").asText())
                .issuedAt(Instant.now().minusSeconds(3601)).expiresAt(Instant.now().minusSeconds(1));
        assertUnauthorized(me("Bearer " + sign(claims.build())));
    }

    @Test
    void rejectsMissingExpirationOrSubject() {
        var profile = signup();
        assertUnauthorized(me("Bearer " + sign(JwtClaimsSet.builder().subject(profile.get("id").asText()).build())));
        assertUnauthorized(me("Bearer " + sign(JwtClaimsSet.builder().expiresAt(Instant.now().plusSeconds(60)).build())));
    }

    @Test
    void oldTokenDoesNotIdentifyRecreatedAccount() {
        var original = signup();
        String token = loginToken();
        var withdrawal = request(token, HttpMethod.DELETE, "/users/me", null);
        assertThat(withdrawal.getStatusCode().value()).isEqualTo(204);
        assertThat(withdrawal.getBody()).isNull();
        assertUnauthorized(me("Bearer " + token));
        assertThat(login(EMAIL, PASSWORD).getStatusCode().value()).isEqualTo(401);
        var replacement = signup();
        assertThat(replacement.get("id")).isNotEqualTo(original.get("id"));
        assertUnauthorized(me("Bearer " + token));
        assertThat(me("Bearer " + loginToken()).getBody()).isEqualTo(replacement);
    }

    @Test
    void previousTokenCannotModifyOrDeleteReplacementAccount() {
        signup();
        String previous = loginToken();
        assertThat(request(previous, HttpMethod.DELETE, "/users/me", null).getStatusCode().value()).isEqualTo(204);
        var replacement = signup();
        String current = loginToken();
        var item = createTodo(current, "새 계정의 항목");

        assertUnauthorized(request(previous, HttpMethod.PUT, "/users/me", Map.of("name", "변경")));
        assertUnauthorized(request(previous, HttpMethod.DELETE, "/users/me", null));
        assertUnauthorized(request(previous, HttpMethod.DELETE, "/todos/" + item.get("id").asLong(), null));
        assertThat(me("Bearer " + current).getBody()).isEqualTo(replacement);
        assertThat(request(current, HttpMethod.GET, "/todos", null).getBody().get(0)).isEqualTo(item);
    }

    @Test
    void updateChangesOnlyMyNameAndReflectsItWithTheSameToken() {
        var original = signup();
        String token = loginToken();
        var other = signup(OTHER);
        String name = "가".repeat(50);
        var result = request(token, HttpMethod.PUT, "/users/me",
                Map.of("name", " " + name + " ", "id", other.get("id").asText(), "email", OTHER));
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody().size()).isEqualTo(3);
        assertThat(result.getBody().get("id")).isEqualTo(original.get("id"));
        assertThat(result.getBody().get("email").asText()).isEqualTo(EMAIL);
        assertThat(result.getBody().get("name").asText()).isEqualTo(name);
        assertThat(me("Bearer " + token).getBody()).isEqualTo(result.getBody());
        assertThat(me("Bearer " + login(OTHER, PASSWORD).getBody().get("access_token").asText()).getBody())
                .isEqualTo(other);
    }

    @Test
    void invalidNamesLeaveProfileIntact() {
        var original = signup();
        String token = loginToken();
        for (var body : java.util.List.of(Map.of(), Map.of("name", "  "), Map.of("name", "가".repeat(51)))) {
            var result = request(token, HttpMethod.PUT, "/users/me", body);
            assertThat(result.getStatusCode().value()).isEqualTo(400);
            assertThat(result.getBody().path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(result.getBody().at("/errors/0/field").asText()).isEqualTo("name");
        }
        assertThat(me("Bearer " + token).getBody()).isEqualTo(original);
    }

    @Test
    void profileChangesRequireAuthentication() {
        assertUnauthorized(request(null, HttpMethod.PUT, "/users/me", Map.of("name", "test")));
        assertUnauthorized(request(null, HttpMethod.DELETE, "/users/me", null));
    }

    @Test
    void withdrawalDeletesOnlyOwnTodosAndRevokesOldToken() {
        signup();
        String token = loginToken();
        signup(OTHER);
        String otherToken = login(OTHER, PASSWORD).getBody().get("access_token").asText();
        createTodo(token, "first");
        createTodo(token, "second");
        var kept = createTodo(otherToken, "other");
        assertThat(request(token, HttpMethod.DELETE, "/users/me", null).getStatusCode().value()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, EMAIL)).isZero();
        assertThat(jdbc.queryForObject("SELECT id FROM todos", Long.class)).isEqualTo(kept.get("id").asLong());
        assertUnauthorized(request(token, HttpMethod.GET, "/todos", null));
        assertUnauthorized(request(token, HttpMethod.DELETE, "/users/me", null));
        assertThat(request(otherToken, HttpMethod.GET, "/todos", null).getBody().get(0)).isEqualTo(kept);
    }

    @Test
    void failedWithdrawalRestoresUserAndTodos() throws SQLException {
        var profile = signup();
        String token = loginToken();
        var item = createTodo(token, "rollback");
        String url;
        try (var connection = jdbc.getDataSource().getConnection()) {
            url = connection.getMetaData().getURL();
        }
        assertThat(url).contains("mode=memory&cache=shared");
        try {
            // Close the separate DDL connection before the server handles DELETE.
            try (var peer = DriverManager.getConnection(url + "&foreign_keys=on");
                 var statement = peer.createStatement()) {
                statement.execute("""
                        CREATE TRIGGER IF NOT EXISTS test_abort_user_delete BEFORE DELETE ON users
                        BEGIN SELECT RAISE(ABORT, 'Simulated DB failure'); END;
                        """);
            }
            var response = request(token, HttpMethod.DELETE, "/users/me", null);
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getBody().path("code").asText()).isEqualTo("INTERNAL_SERVER_ERROR");
            assertThat(response.getBody().toString()).doesNotContain("Simulated DB failure", "SQLITE");
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS test_abort_user_delete;");
        }
        assertThat(me("Bearer " + token).getBody()).isEqualTo(profile);
        assertThat(request(token, HttpMethod.GET, "/todos", null).getBody().get(0)).isEqualTo(item);
        assertThat(request(token, HttpMethod.DELETE, "/users/me", null).getStatusCode().value()).isEqualTo(204);
    }

    private JsonNode createTodo(String token, String title) {
        var response = request(token, HttpMethod.POST, "/todos", Map.of("title", title));
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return response.getBody();
    }

    private ResponseEntity<JsonNode> request(String token, HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private String sign(JwtClaimsSet claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private JsonNode signup() {
        return signup(EMAIL);
    }

    private JsonNode signup(String email) {
        var response = http.postForEntity("/users/signup",
                Map.of("email", email, "password", PASSWORD, "name", "회원"), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return response.getBody();
    }

    private String loginToken() {
        var response = login(" AUTH@EXAMPLE.COM ", PASSWORD);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(response.getBody().size()).isOne();
        return response.getBody().get("access_token").asText();
    }

    private ResponseEntity<JsonNode> login(String email, String password) {
        return http.postForEntity("/users/login", Map.of("email", email, "password", password), JsonNode.class);
    }

    private ResponseEntity<JsonNode> me(String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null) {
            headers.set(HttpHeaders.AUTHORIZATION, authorization);
        }
        return http.exchange("/users/me", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private void assertUnauthorized(ResponseEntity<JsonNode> result) {
        assertThat(result.getStatusCode().value()).isEqualTo(401);
        assertThat(result.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(result.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(result.getBody().path("message").asText()).isEqualTo("인증이 필요합니다.");
        assertThat(result.getBody().path("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(result.getBody().path("status").asInt()).isEqualTo(401);
        assertThat(result.getBody().size()).isEqualTo(3);
    }
}
