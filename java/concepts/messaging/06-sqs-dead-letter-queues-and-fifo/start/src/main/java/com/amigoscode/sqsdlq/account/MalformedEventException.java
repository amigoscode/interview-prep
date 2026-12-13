package com.amigoscode.sqsdlq.account;

/** The message body is not an account event: broken JSON, or a field missing. It will fail every time. */
public class MalformedEventException extends RuntimeException {

    public MalformedEventException(String message) {
        super(message);
    }
}
