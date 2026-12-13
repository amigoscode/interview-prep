package com.amigoscode.authz;

import com.amigoscode.authz.invoice.InvoiceNotFoundException;
import com.amigoscode.authz.login.BadLoginException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Errors from the controllers leave the API as RFC 9457 ProblemDetail (application/problem+json).
 * Extending ResponseEntityExceptionHandler gives Spring's own exceptions the right status for free:
 * a body that cannot be read or fails validation is a 400.
 *
 * <p>There is deliberately no catch-all {@code @ExceptionHandler(Exception.class)} here. An
 * AccessDeniedException thrown by {@code @PreAuthorize} has to travel up to Spring Security, which
 * turns it into a 403. A catch-all would swallow it and answer 500.
 *
 * <p>401 and 403 from the security filters never reach this class: see security/SecurityProblems.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(InvoiceNotFoundException.class)
    public ProblemDetail notFound(InvoiceNotFoundException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problem.setTitle("Invoice not found");
        return problem;
    }

    @ExceptionHandler(BadLoginException.class)
    public ProblemDetail badLogin(BadLoginException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage());
        problem.setTitle("Login failed");
        return problem;
    }
}
