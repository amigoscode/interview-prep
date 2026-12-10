package com.amigoscode.interview.error;

/** Thrown when the request body refers to something that does not exist. Mapped to 400. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }

}
