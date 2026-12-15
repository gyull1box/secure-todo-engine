package com.example.todo.global.error;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record ErrorResponse(
        int status,
        String code,
        String message,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FieldViolation> errors
) {
    public static ErrorResponse of(ErrorCode code) {
        return new ErrorResponse(code.status().value(), code.name(), code.message(), List.of());
    }

    public static ErrorResponse validation(List<FieldViolation> errors) {
        ErrorCode code = ErrorCode.VALIDATION_FAILED;
        return new ErrorResponse(code.status().value(), code.name(), code.message(), List.copyOf(errors));
    }

    public record FieldViolation(String field, String message) {}
}
