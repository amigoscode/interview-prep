package com.amigoscode.resilience.web;

import com.amigoscode.resilience.pricing.UnknownProductException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns exceptions into answers for our caller. Every body is a ProblemDetail with a "code" the
 * caller can switch on.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    // TODO Task 2: nothing here for a provider that times out or fails: our caller gets a 500.

    @ExceptionHandler(UnknownProductException.class)
    ProblemDetail unknownProduct(UnknownProductException e) {
        return problem(HttpStatus.NOT_FOUND, "UNKNOWN_PRODUCT", e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }
}
