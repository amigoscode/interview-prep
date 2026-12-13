package com.amigoscode.kafkaretries.email;

/** The mail provider did not answer in time. The next try may well work. */
public class EmailTimeoutException extends RuntimeException {

    public EmailTimeoutException(String message) {
        super(message);
    }
}
