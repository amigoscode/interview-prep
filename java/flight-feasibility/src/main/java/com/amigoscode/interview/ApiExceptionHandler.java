package com.amigoscode.interview;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Tasks 8 and 9. A request the API cannot understand is a {@code 400} with an RFC 9457
 * {@code application/problem+json} body; it never reaches the rules.
 *
 * <p>There is deliberately no {@code @ExceptionHandler(Exception.class)}: a genuine bug stays a
 * {@code 500}, logged with its stack trace by the container, instead of a tidy response that hides
 * it. Extending {@link ResponseEntityExceptionHandler} keeps Spring's own answers for the rest
 * (405, 415, ...) in the same format.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    /** {@code @Valid} failed: one entry per invalid field, all of them at once. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new TreeMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        ProblemDetail body = problem("Invalid flight plan", "The flight plan has invalid fields", errors);
        return handleExceptionInternal(e, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    /**
     * The body is missing, is not JSON, or has a value of the wrong type ({@code "25:99"} for a
     * time). Name the field when Jackson knows it; never echo the parser's message, which leaks
     * class names.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String field = fieldPath(e);
        ProblemDetail body = field.isEmpty()
                ? problem("Malformed request", "The request body is missing or is not valid JSON", Map.of())
                : problem("Malformed request", "Field '" + field + "' has a value that cannot be read",
                        Map.of(field, "has an invalid value"));
        return handleExceptionInternal(e, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    private static String fieldPath(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof JacksonException jackson) {
            return jackson.getPath().stream()
                    .map(reference -> reference.getPropertyName() != null
                            ? reference.getPropertyName()
                            : "[" + reference.getIndex() + "]")
                    .collect(Collectors.joining("."));
        }
        return "";
    }

    private static ProblemDetail problem(String title, String detail, Map<String, String> errors) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        problem.setTitle(title);
        if (!errors.isEmpty()) {
            problem.setProperty("errors", errors);
        }
        return problem;
    }
}
