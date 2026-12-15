package com.example.todo.global.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtConfigTest {
    private final JwtConfig config = new JwtConfig();

    @Test
    void rejectsMalformedOrShortSecrets() {
        String tooShort = Base64.getEncoder().encodeToString(new byte[31]);
        assertThatThrownBy(() -> config.jwtKey(tooShort)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.jwtKey("invalid!")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configuredSecretCanBeReloaded() {
        String encoded = Base64.getEncoder().encodeToString(config.jwtKey("").getEncoded());
        var key = config.jwtKey(encoded);
        assertThat(key.getAlgorithm()).isEqualTo("HmacSHA256");
        String subject = UUID.randomUUID().toString();
        String token = new AccessTokenIssuer(config.jwtEncoder(key)).issue(subject);
        var decoded = config.jwtDecoder(config.jwtKey(encoded)).decode(token);
        assertThat(decoded.getSubject()).isEqualTo(subject);
        assertThat(decoded.getHeaders().get("alg")).isEqualTo("HS256");
    }

    @Test
    void newTemporaryKeyRejectsPreviouslyIssuedToken() {
        var key = config.jwtKey("");
        assertThat(key.getEncoded()).hasSize(32);
        String token = new AccessTokenIssuer(config.jwtEncoder(key)).issue(UUID.randomUUID().toString());
        var nextDecoder = config.jwtDecoder(config.jwtKey(""));
        assertThatThrownBy(() -> nextDecoder.decode(token)).isInstanceOf(JwtException.class);
    }
}
