package com.amigoscode.interview.error;

/** Thrown when the resource named in the URL does not exist. Mapped to 404. */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }

}
