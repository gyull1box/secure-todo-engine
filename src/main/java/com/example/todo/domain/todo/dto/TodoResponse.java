package com.example.todo.domain.todo.dto;

import com.example.todo.domain.todo.entity.Todo;

import java.time.Instant;

public record TodoResponse(Long id, String title, String content, boolean completed,
                           Instant createdAt, Instant updatedAt) {
    public static TodoResponse from(Todo todo) {
        return new TodoResponse(todo.getId(), todo.getTitle(), todo.getContent(),
                todo.isCompleted(), todo.getCreatedAt(), todo.getUpdatedAt());
    }
}
