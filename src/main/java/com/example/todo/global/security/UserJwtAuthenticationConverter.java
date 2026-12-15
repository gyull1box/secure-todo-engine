package com.example.todo.global.security;

import com.example.todo.domain.user.dto.UserResponse;
import com.example.todo.domain.user.repository.UserRepository;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class UserJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final UserRepository users;

    public UserJwtAuthenticationConverter(UserRepository users) {
        this.users = users;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        var user = users.findBySubject(jwt.getSubject())
                .orElseThrow(() -> new InvalidBearerTokenException("Unknown subject"));
        var principal = new AuthenticatedUser(user.getId(), UserResponse.from(user));
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
    }
}
