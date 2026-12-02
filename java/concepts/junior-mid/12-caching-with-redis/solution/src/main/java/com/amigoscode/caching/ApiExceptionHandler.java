package com.amigoscode.caching;

import com.amigoscode.caching.product.InvalidRequestException;
import com.amigoscode.caching.product.ProductNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Anything not listed here, including "Redis is not reachable" or a value Redis cannot serialize, becomes a 500. */
@RestControllerAdvice
public class ApiExceptionHandler {

    public record ApiError(String code, String message) {
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ResponseEntity<ApiError> notFound(ProductNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", e);
    }

    @ExceptionHandler(InvalidRequestException.class)
    public ResponseEntity<ApiError> badRequest(InvalidRequestException e) {
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", e);
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String code, RuntimeException e) {
        return ResponseEntity.status(status).body(new ApiError(code, e.getMessage()));
    }
}
