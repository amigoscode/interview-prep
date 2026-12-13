package com.amigoscode.kafkaretries.fulfilment;

/** The event can be read, but it breaks a business rule. Trying again will never change that. */
public class InvalidOrderException extends RuntimeException {

    public InvalidOrderException(String message) {
        super(message);
    }
}
