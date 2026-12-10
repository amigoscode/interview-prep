package com.amigoscode.interview.error;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * The one error shape every endpoint returns. {@code errors} maps a field to what is wrong with
 * it and only appears on validation errors.
 */
public record ErrorResponse(
        int status,
        String message,
        Instant timestamp,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> errors) {

    public static ErrorResponse of(int status, String message, Map<String, String> errors) {
        return new ErrorResponse(status, message, Instant.now(), errors);
    }

}
