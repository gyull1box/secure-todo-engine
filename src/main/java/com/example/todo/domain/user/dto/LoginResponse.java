package com.example.todo.domain.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record LoginResponse(@JsonProperty("access_token") String accessToken) {
    @Override
    public String toString() {
        return "LoginResponse[redacted]";
    }
}
