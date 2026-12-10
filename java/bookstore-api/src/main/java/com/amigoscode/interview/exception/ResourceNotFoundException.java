package com.amigoscode.interview.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when a resource looked up by id does not exist. Maps to 404 Not Found.
 * The {@code @ResponseStatus} keeps the 404 even without the global handler (Task 1 on its own).
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String resource, Long id) {
        super(resource + " not found with id: " + id);
    }

}
