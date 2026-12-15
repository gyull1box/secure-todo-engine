package com.example.todo.domain.todo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateTodoRequest(
        @NotBlank(message = "제목은 필수입니다.")
        @Size(max = 100, message = "제목은 100자 이하여야 합니다.")
        String title,

        @Size(max = 5000, message = "내용은 5,000자 이하여야 합니다.")
        String content,

        boolean completed
) {
    public CreateTodoRequest {
        title = (title == null) ? null : title.trim();
    }
}
