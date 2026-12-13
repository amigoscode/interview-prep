package com.amigoscode.batching;

import com.amigoscode.batching.imports.BadCsvException;
import com.amigoscode.batching.imports.ImportStrategy.UnknownStrategyException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Anything not listed here becomes a 500. */
@RestControllerAdvice
public class ApiExceptionHandler {

    /** {@code line} is the line of the CSV file that was rejected, or null. */
    public record ApiError(String code, String message, Integer line) {
    }

    @ExceptionHandler(BadCsvException.class)
    public ResponseEntity<ApiError> badCsv(BadCsvException e) {
        return ResponseEntity.badRequest().body(new ApiError("BAD_CSV", e.getMessage(), e.line()));
    }

    @ExceptionHandler(UnknownStrategyException.class)
    public ResponseEntity<ApiError> unknownStrategy(UnknownStrategyException e) {
        return ResponseEntity.badRequest().body(new ApiError("UNKNOWN_STRATEGY", e.getMessage(), null));
    }

    /** A row the database refused, for example a negative price or a SKU that already exists. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> rejected(DataIntegrityViolationException e) {
        String reason = e.getMostSpecificCause().getMessage();
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(new ApiError("IMPORT_REJECTED",
                "Nothing was imported: the database refused a row. " + firstLine(reason), null));
    }

    private static String firstLine(String text) {
        return text == null ? "" : text.lines().findFirst().orElse("");
    }
}
