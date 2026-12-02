package com.amigoscode.virtualthreads.airline;

/** The airline answered 429 Too Many Requests: too many calls were in progress at once. */
public class AirlineBusyException extends RuntimeException {

    public AirlineBusyException(String message) {
        super(message);
    }
}
