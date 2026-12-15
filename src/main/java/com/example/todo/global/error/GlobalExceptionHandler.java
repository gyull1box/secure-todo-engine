package com.example.todo.global.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Comparator;
import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusiness(BusinessException ex) {
        return ResponseEntity.status(ex.code().status()).body(ErrorResponse.of(ex.code()));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<ErrorResponse.FieldViolation> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> new ErrorResponse.FieldViolation(error.getField(), error.getDefaultMessage()))
                .sorted(Comparator.comparing(ErrorResponse.FieldViolation::field))
                .toList();
        return super.handleExceptionInternal(ex, ErrorResponse.validation(errors), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // Keep MVC's status and headers (e.g. Allow) without returning parser or binding details.
        ErrorResponse response = switch (status.value()) {
            case 400 -> ErrorResponse.of(ErrorCode.INVALID_REQUEST);
            case 401 -> ErrorResponse.of(ErrorCode.UNAUTHORIZED);
            case 403 -> ErrorResponse.of(ErrorCode.FORBIDDEN);
            case 404 -> ErrorResponse.of(ErrorCode.RESOURCE_NOT_FOUND);
            case 405 -> ErrorResponse.of(ErrorCode.METHOD_NOT_ALLOWED);
            case 415 -> ErrorResponse.of(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
            case 500 -> ErrorResponse.of(ErrorCode.INTERNAL_SERVER_ERROR);
            default -> new ErrorResponse(status.value(), "HTTP_ERROR", "요청을 처리할 수 없습니다.", List.of());
        };
        return super.handleExceptionInternal(ex, response, headers, status, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        // Exception messages can contain SQL, credentials or request values.
        StackTraceElement[] trace = ex.getStackTrace();
        log.error("Unexpected exception: {} at {}", ex.getClass().getName(),
                trace.length == 0 ? "unknown" : trace[0]);
        return ResponseEntity.internalServerError().body(ErrorResponse.of(ErrorCode.INTERNAL_SERVER_ERROR));
    }
}
