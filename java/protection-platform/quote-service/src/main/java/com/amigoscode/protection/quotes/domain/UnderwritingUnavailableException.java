package com.amigoscode.protection.quotes.domain;

/** The insurer could not be asked: down, erroring or too slow. Says nothing about the applicant. */
public class UnderwritingUnavailableException extends RuntimeException {

    public UnderwritingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
