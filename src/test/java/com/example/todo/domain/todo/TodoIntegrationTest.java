package com.example.todo.domain.todo;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TodoIntegrationTest {
    private static final String OWNER = "todo-owner@example.com";
    private static final String OTHER = "todo-other@example.com";
    private static final Map<String, Object> EDIT = Map.of("title", "수정", "completed", true);

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM todos WHERE user_id IN (SELECT id FROM users WHERE email IN (?, ?))", OWNER, OTHER);
        jdbc.update("DELETE FROM users WHERE email IN (?, ?)", OWNER, OTHER);
    }

    @Test
    void createListReadUpdateDelete() {
        String token = register(OWNER);
        assertThat(call(token, GET, "", null, 200).isEmpty()).isTrue();
        JsonNode created = call(token, POST, "", Map.of("title", "  첫 작업  ", "content", "내용"), 201);
        assertThat(created.size()).isEqualTo(6);
        assertThat(created.get("title").asText()).isEqualTo("첫 작업");
        assertThat(created.get("completed").asBoolean()).isFalse();
        assertThat(created.get("content").asText()).isEqualTo("내용");
        String path = "/" + created.get("id").asLong();
        assertThat(call(token, GET, "", null, 200).get(0)).isEqualTo(created);
        assertThat(call(token, GET, path, null, 200)).isEqualTo(created);

        JsonNode updated = call(token, PUT, path, EDIT, 200);
        assertThat(updated.get("completed").asBoolean()).isTrue();
        assertThat(updated.get("title").asText()).isEqualTo("수정");
        assertThat(updated.get("content").isNull()).isTrue();
        assertThat(updated.get("createdAt")).isEqualTo(created.get("createdAt"));
        assertThat(call(token, GET, path, null, 200)).isEqualTo(updated);
        assertThat(call(token, DELETE, path, null, 204)).isNull();
        assertThat(call(token, GET, "", null, 200).isEmpty()).isTrue();
        assertNotFound(call(token, GET, path, null, 404));
    }

    @Test
    void explicitNullTitleReturnsFieldErrorWithoutChangingData() {
        String token = register(OWNER);
        var body = new HashMap<>(EDIT);
        body.put("title", null);
        assertInvalid(call(token, POST, "", body, 400), "title");
        assertThat(call(token, GET, "", null, 200).isEmpty()).isTrue();

        JsonNode original = call(token, POST, "", EDIT, 201);
        String path = "/" + original.get("id").asLong();
        assertInvalid(call(token, PUT, path, body, 400), "title");
        assertThat(call(token, GET, path, null, 200)).isEqualTo(original);
    }

    @Test
    void ownerDisappearingAtInsertReturnsConflictAndRollsBack() {
        String token = register(OWNER);
        assertThat(jdbc.queryForObject("PRAGMA foreign_keys", Integer.class)).isOne();
        // Reproduce the missing owner after authentication without racing two HTTP threads.
        jdbc.execute("""
                CREATE TRIGGER IF NOT EXISTS test_remove_owner_before_insert BEFORE INSERT ON todos
                BEGIN
                    DELETE FROM users WHERE id = NEW.user_id;
                END
                """);
        try {
            JsonNode error = call(token, POST, "", EDIT, 409);
            assertThat(error.path("code").asText()).isEqualTo("TODO_OWNER_CONFLICT");
            assertThat(error.path("status").asInt()).isEqualTo(409);
            assertThat(error.toString()).doesNotContain("SQLITE", "FOREIGN KEY");
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS test_remove_owner_before_insert");
        }
        assertThat(call(token, GET, "", null, 200).isEmpty()).isTrue();
        assertThat(call(token, POST, "", EDIT, 201).get("id").asLong()).isPositive();
    }

    @Test
    void missingTodoReturns404ForAllItemOperations() {
        String token = register(OWNER);
        assertNotFound(call(token, GET, "/999", null, 404));
        assertNotFound(call(token, PUT, "/999", EDIT, 404));
        assertNotFound(call(token, DELETE, "/999", null, 404));
    }

    @Test
    void anotherUserCannotReadChangeOrRemoveAnItem() {
        String owner = register(OWNER);
        String other = register(OTHER);
        JsonNode original = call(owner, POST, "", Map.of("title", "비공개"), 201);
        String path = "/" + original.get("id").asLong();
        JsonNode missing = call(other, GET, "/999", null, 404);
        assertNotFound(missing);
        assertThat(call(other, GET, path, null, 404)).isEqualTo(missing);
        assertThat(call(other, PUT, path, EDIT, 404)).isEqualTo(missing);
        assertThat(call(other, DELETE, path, null, 404)).isEqualTo(missing);
        assertThat(call(owner, GET, path, null, 200)).isEqualTo(original);
    }

    @Test
    void listsOnlyOwnItemsNewestFirstAndIgnoresSuppliedOwner() {
        String owner = register(OWNER);
        String other = register(OTHER);
        Long otherId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, OTHER);
        JsonNode first = call(owner, POST, "", Map.of("title", "첫 번째", "userId", otherId), 201);
        JsonNode second = call(owner, POST, "", EDIT, 201);
        JsonNode third = call(other, POST, "", Map.of("title", "세 번째"), 201);
        assertThat(second.get("completed").asBoolean()).isTrue();
        JsonNode list = call(owner, GET, "", null, 200);
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0)).isEqualTo(second);
        assertThat(list.get(1)).isEqualTo(first);
        JsonNode others = call(other, GET, "", null, 200);
        assertThat(others.size()).isOne();
        assertThat(others.get(0)).isEqualTo(third);
    }

    @Test
    void searchMatchesOnlyMyTitlesInListOrder() {
        String owner = register(OWNER);
        String other = register(OTHER);
        var first = call(owner, POST, "", Map.of("title", "과제 검토"), 201);
        var second = call(owner, POST, "", Map.of("title", "최종 과제"), 201);
        call(owner, POST, "", Map.of("title", "다른 제목", "content", "과제"), 201);
        call(other, POST, "", Map.of("title", "타인 과제"), 201);
        var results = search(owner, " 과제 ");
        assertThat(results.size()).isEqualTo(2);
        assertThat(results.get(0)).isEqualTo(second);
        assertThat(results.get(1)).isEqualTo(first);
        assertThat(search(owner, "없는키워드").isEmpty()).isTrue();
        assertThat(call(owner, GET, "/" + first.get("id").asLong(), null, 200)).isEqualTo(first);
    }

    @Test
    void searchTreatsLikeMetacharactersAsText() {
        String token = register(OWNER);
        var literal = call(token, POST, "", Map.of("title", "할인!50%_완료"), 201);
        call(token, POST, "", Map.of("title", "할인50원 완료"), 201);
        for (String keyword : new String[]{"!", "%", "_", "!50%_"}) {
            JsonNode matches = search(token, keyword);
            assertThat(matches.size()).as(keyword).isOne();
            assertThat(matches.get(0)).isEqualTo(literal);
        }
    }

    @Test
    void searchRequiresAuthenticationAndNonBlankKeyword() {
        assertUnauthorized(call(null, GET, "/search?keyword=test", null, 401));
        String token = register(OWNER);
        JsonNode missing = call(token, GET, "/search", null, 400);
        assertThat(missing.size()).isEqualTo(3);
        assertThat(missing.path("status").asInt()).isEqualTo(400);
        assertThat(missing.path("code").asText()).isEqualTo("INVALID_REQUEST");
        assertThat(missing.path("message").asText()).isEqualTo("요청 형식이 올바르지 않습니다.");
        for (String path : new String[]{"/search?keyword=", "/search?keyword=   "}) {
            assertThat(call(token, GET, path, null, 400)).isEqualTo(missing);
        }
    }

    private JsonNode search(String token, String keyword) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var response = http.exchange("/todos/search?keyword={keyword}", GET,
                new HttpEntity<>(headers), JsonNode.class, keyword);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().isArray()).isTrue();
        return response.getBody();
    }

    @Test
    void updateCannotTransferOwnershipAndAllowsExplicitFalse() {
        String owner = register(OWNER);
        String other = register(OTHER);
        Long otherId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, OTHER);
        var todo = call(owner, POST, "", EDIT, 201);
        String path = "/" + todo.get("id").asLong();
        var body = Map.of("title", "  다시 열기  ", "completed", false, "userId", otherId, "ownerId", otherId);
        var updated = call(owner, PUT, path, body, 200);
        assertThat(updated.get("title").asText()).isEqualTo("다시 열기");
        assertThat(updated.get("completed").booleanValue()).isFalse();
        assertThat(call(owner, GET, path, null, 200)).isEqualTo(updated);
        assertNotFound(call(other, GET, path, null, 404));
        assertThat(call(other, GET, "", null, 200).isEmpty()).isTrue();
    }

    @Test
    void listAndSearchUseIdToBreakTimestampTies() {
        String token = register(OWNER);
        long first = call(token, POST, "", EDIT, 201).get("id").asLong();
        long second = call(token, POST, "", EDIT, 201).get("id").asLong();
        long third = call(token, POST, "", EDIT, 201).get("id").asLong();
        // Make timestamp order differ from ID order, with a tie between the newest two.
        jdbc.update("UPDATE todos SET created_at = 2000 WHERE id IN (?, ?)", first, second);
        jdbc.update("UPDATE todos SET created_at = 1000 WHERE id = ?", third);
        for (JsonNode rows : java.util.List.of(call(token, GET, "", null, 200), search(token, "수정"))) {
            assertThat(rows.size()).isEqualTo(3);
            assertThat(rows.get(0).get("id").asLong()).isEqualTo(second);
            assertThat(rows.get(1).get("id").asLong()).isEqualTo(first);
            assertThat(rows.get(2).get("id").asLong()).isEqualTo(third);
        }
    }

    @Test
    void repeatedDeleteReturnsNotFoundAndOtherItemsRemain() {
        String token = register(OWNER);
        var removed = call(token, POST, "", EDIT, 201);
        var remaining = call(token, POST, "", Map.of("title", "다른 항목"), 201);
        String path = "/" + removed.get("id").asLong();
        assertThat(call(token, DELETE, path, null, 204)).isNull();
        assertNotFound(call(token, DELETE, path, null, 404));
        assertThat(call(token, GET, "", null, 200).get(0)).isEqualTo(remaining);
        assertThat(search(token, "수정").isEmpty()).isTrue();
    }

    @Test
    void invalidInputsNeverChangeStoredData() {
        String token = register(OWNER);
        var valid = Map.of("title", "가".repeat(100), "content", "나".repeat(5000));
        JsonNode item = call(token, POST, "", valid, 201);
        String path = "/" + item.get("id").asLong();
        assertInvalid(call(token, POST, "", Map.of(), 400), "title");
        assertInvalid(call(token, POST, "", Map.of("title", "  "), 400), "title");
        assertInvalid(call(token, POST, "", Map.of("title", "가".repeat(101)), 400), "title");
        assertInvalid(call(token, POST, "", Map.of("title", "제목", "content", "나".repeat(5001)), 400), "content");
        assertInvalid(call(token, PUT, path, Map.of("title", "수정"), 400), "completed");
        assertInvalid(call(token, PUT, path, Map.of("title", " ", "completed", true), 400), "title");
        assertThat(call(token, GET, "", null, 200).size()).isOne();
        assertThat(call(token, GET, path, null, 200)).isEqualTo(item);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "PUT", "DELETE"})
    void anonymousItemRequestReturns401(String method) {
        assertUnauthorized(call(null, HttpMethod.valueOf(method), "/1", method.equals("PUT") ? EDIT : null, 401));
    }

    @Test
    void anonymousCollectionRequestsReturn401() {
        assertUnauthorized(call(null, POST, "", EDIT, 401));
        assertUnauthorized(call(null, GET, "", null, 401));
    }

    private String register(String email) {
        String password = "TodoTest42!";
        var signup = http.postForEntity("/users/signup",
                Map.of("email", email, "password", password, "name", "회원"), JsonNode.class);
        assertThat(signup.getStatusCode().value()).isEqualTo(201);
        var login = http.postForEntity("/users/login", Map.of("email", email, "password", password), JsonNode.class);
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        return login.getBody().get("access_token").asText();
    }

    private JsonNode call(String token, HttpMethod method, String path, Object body, int status) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        var response = http.exchange("/todos" + path, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode().value()).as("%s /todos%s", method, path).isEqualTo(status);
        return response.getBody();
    }

    private void assertNotFound(JsonNode body) {
        assertThat(body.path("code").asText()).isEqualTo("TODO_NOT_FOUND");
        assertThat(body.path("status").asInt()).isEqualTo(404);
    }

    private void assertInvalid(JsonNode body, String field) {
        assertThat(body.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.at("/errors/0/field").asText()).isEqualTo(field);
    }

    private void assertUnauthorized(JsonNode body) {
        assertThat(body.path("code").asText()).isEqualTo("UNAUTHORIZED");
    }
}
