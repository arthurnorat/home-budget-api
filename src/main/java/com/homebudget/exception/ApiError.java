package com.homebudget.exception;

import org.springframework.http.HttpStatus;

import java.util.Map;

// Clients branch on `code`; `message` may change. `errors` is empty when the error is not about a field.
public record ApiError(
        int status,
        String code,
        String message,
        Map<String, String> errors
) {
    public static ApiError of(HttpStatus status, String code, String message) {
        return new ApiError(status.value(), code, message, Map.of());
    }

    public static ApiError of(HttpStatus status, String code, String message, Map<String, String> errors) {
        return new ApiError(status.value(), code, message, errors);
    }

    // The status name doubles as the code, e.g. METHOD_NOT_ALLOWED
    public static ApiError of(HttpStatus status) {
        return of(status, status.name(), status.getReasonPhrase());
    }
}
