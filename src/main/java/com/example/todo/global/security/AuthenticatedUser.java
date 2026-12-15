package com.example.todo.global.security;

import com.example.todo.domain.user.dto.UserResponse;

public record AuthenticatedUser(Long userId, UserResponse profile) {
}
