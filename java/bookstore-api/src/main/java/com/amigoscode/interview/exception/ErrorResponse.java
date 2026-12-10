package com.amigoscode.interview.exception;

import java.time.Instant;

/** The one error body every endpoint returns. No stack trace, no exception class names. */
public record ErrorResponse(Instant timestamp, int status, String message, String path) {

    public static ErrorResponse of(int status, String message, String path) {
        return new ErrorResponse(Instant.now(), status, message, path);
    }

}
