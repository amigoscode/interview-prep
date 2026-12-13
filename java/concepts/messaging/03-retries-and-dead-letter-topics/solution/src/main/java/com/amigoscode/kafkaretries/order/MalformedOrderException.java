package com.amigoscode.kafkaretries.order;

/** The bytes of a record are not an order event. Trying again will never change that. */
public class MalformedOrderException extends RuntimeException {

    public MalformedOrderException(String message) {
        super(message);
    }
}
