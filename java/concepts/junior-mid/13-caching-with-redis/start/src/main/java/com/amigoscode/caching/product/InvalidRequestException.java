package com.amigoscode.caching.product;

/** The client sent something the API cannot accept. Becomes a 400. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
