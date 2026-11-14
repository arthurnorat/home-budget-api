package com.homebudget.exception;

import org.springframework.http.HttpStatus;

import java.util.Map;

// The single body of every error response of the API.
// `code` is the stable identifier clients branch on; `message` and the texts inside `errors` are meant for
// developers and may change. `errors` maps a field or parameter name to its problem and is empty when the
// error is not about a specific field.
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

    // Fallback for errors raised by the framework itself: the code is the name of the HTTP status
    public static ApiError of(HttpStatus status) {
        return of(status, status.name(), status.getReasonPhrase());
    }
}
