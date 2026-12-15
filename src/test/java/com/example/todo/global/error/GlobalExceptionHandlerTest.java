package com.example.todo.global.error;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({GlobalExceptionHandlerTest.ProbeController.class, GlobalExceptionHandlerTest.ProbeSecurity.class})
class GlobalExceptionHandlerTest {
    @TestConfiguration
    static class ProbeSecurity {
        @Bean
        @Order(1)
        SecurityFilterChain probes(HttpSecurity http) throws Exception {
            return http.securityMatcher("/probe", "/probe/**", "/missing")
                    .csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
        }
    }

    @Autowired TestRestTemplate http;

    @TestComponent
    @RestController
    @RequestMapping("/probe")
    static class ProbeController {
        record Input(@NotBlank(message = "제목은 필수입니다.") String title, String password) {}

        @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
        void submit(@Valid @RequestBody Input input) {}

        @GetMapping("/business/{code}")
        void business(@PathVariable ErrorCode code) {
            throw new BusinessException(code);
        }

        @GetMapping("/item/{id}")
        void lookup(@PathVariable long id, @RequestParam String keyword) {}

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException("secret SQL detail");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "/probe/business/TODO_NOT_FOUND,404,TODO_NOT_FOUND",
            "/probe/business/EMAIL_ALREADY_EXISTS,409,EMAIL_ALREADY_EXISTS",
            "/probe/business/INVALID_CREDENTIALS,401,INVALID_CREDENTIALS",
            "/missing,404,RESOURCE_NOT_FOUND",
            "/probe/item/secret,400,INVALID_REQUEST",
            "/probe/item/1,400,INVALID_REQUEST",
            "/probe/unexpected,500,INTERNAL_SERVER_ERROR"
    })
    void returnsConsistentError(String path, int status, String code) {
        var result = http.getForEntity(path, JsonNode.class);
        assertError(result, status, code);
        assertThat(result.getBody().size()).isEqualTo(3);
    }

    @Test
    void keepsAllowedMethodsHeader() {
        var result = http.getForEntity("/probe", JsonNode.class);
        assertError(result, 405, "METHOD_NOT_ALLOWED");
        assertThat(result.getHeaders().getAllow()).contains(HttpMethod.POST);
    }

    @Test
    void rejectsUnsupportedMediaType() {
        assertError(post("secret", MediaType.TEXT_PLAIN), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void hidesMalformedJson() {
        assertError(post("{\"secret\":", MediaType.APPLICATION_JSON), 400, "INVALID_REQUEST");
    }

    @Test
    void validationShowsOnlyFieldAndMessage() {
        var result = post("""
                {"title":"  ", "password":"secret"}
                """, MediaType.APPLICATION_JSON);
        assertError(result, 400, "VALIDATION_FAILED");
        JsonNode errors = result.getBody().path("errors");
        assertThat(errors.size()).isOne();
        assertThat(errors.get(0).size()).isEqualTo(2);
        assertThat(errors.at("/0/field").asText()).isEqualTo("title");
        assertThat(errors.at("/0/message").asText()).isEqualTo("제목은 필수입니다.");
    }

    private ResponseEntity<JsonNode> post(String body, MediaType type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(type);
        return http.postForEntity("/probe", new HttpEntity<>(body, headers), JsonNode.class);
    }

    private void assertError(ResponseEntity<JsonNode> result, int status, String code) {
        assertThat(result.getStatusCode().value()).isEqualTo(status);
        assertThat(result.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
        JsonNode body = result.getBody();
        assertThat(body.path("status").asInt()).isEqualTo(status);
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("message").asText()).isNotBlank();
        assertThat(body.toString()).doesNotContain("secret", "Exception", "stackTrace", "rejectedValue");
    }
}
