package com.amigoscode.errors;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * "One place for all errors." Whatever goes wrong, the client gets a 500 and everything we know,
 * and the log gets an ERROR with the stack trace.
 *
 * TODO Task 2: this catches every exception, including the ones Spring throws for a bad request,
 * and calls all of them a server error. It also sends class names and stack frames to the client.
 * TODO Task 6: every one of them is logged as an ERROR, a typo in an order id included. And when
 * there is a real bug, can anybody match the client's complaint to the right log entry?
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handle(Exception e) {
        log.error("Request failed", e);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getClass().getName());
        body.put("message", e.getMessage());
        body.put("trace", Arrays.stream(e.getStackTrace()).limit(3).map(StackTraceElement::toString).toList());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}
