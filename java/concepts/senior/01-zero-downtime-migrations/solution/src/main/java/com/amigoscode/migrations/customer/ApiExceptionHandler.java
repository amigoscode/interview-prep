package com.amigoscode.migrations.customer;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A failed request is a 500 with a one-line reason, so the demo can show what went wrong. */
@RestControllerAdvice
class ApiExceptionHandler {

    /** A SQL statement failed: the reason is the database's own message, for example a missing column. */
    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> databaseError(DataAccessException e) {
        return error(e.getMostSpecificCause());
    }

    @ExceptionHandler(UnsupportedOperationException.class)
    ResponseEntity<Map<String, String>> notWrittenYet(UnsupportedOperationException e) {
        return error(e);
    }

    private static ResponseEntity<Map<String, String>> error(Throwable cause) {
        String message = cause.getMessage();
        String firstLine = message == null ? cause.getClass().getSimpleName() : message.lines().findFirst().orElse("");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", firstLine));
    }
}
