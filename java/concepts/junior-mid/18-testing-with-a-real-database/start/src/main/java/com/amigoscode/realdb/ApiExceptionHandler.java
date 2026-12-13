package com.amigoscode.realdb;

import com.amigoscode.realdb.catalogue.BookNotFoundException;
import com.amigoscode.realdb.subscription.InvalidEmailException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(BookNotFoundException.class)
    ResponseEntity<Map<String, String>> notFound(BookNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", "BOOK_NOT_FOUND", "message", e.getMessage()));
    }

    @ExceptionHandler(InvalidEmailException.class)
    ResponseEntity<Map<String, String>> invalidEmail(InvalidEmailException e) {
        return ResponseEntity.badRequest().body(Map.of("code", "INVALID_EMAIL", "message", e.getMessage()));
    }
}
