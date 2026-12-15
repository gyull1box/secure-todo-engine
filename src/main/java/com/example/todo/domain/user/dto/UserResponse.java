package com.example.todo.domain.user.dto;

import com.example.todo.domain.user.entity.User;

public record UserResponse(String id, String email, String name) {
    public static UserResponse from(User user) {
        return new UserResponse(user.getSubject(), user.getEmail(), user.getName());
    }
}
