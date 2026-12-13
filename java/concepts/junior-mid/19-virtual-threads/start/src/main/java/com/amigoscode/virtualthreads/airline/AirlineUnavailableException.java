package com.amigoscode.virtualthreads.airline;

/** The airline could not be reached, or answered with an error. */
public class AirlineUnavailableException extends RuntimeException {

    public AirlineUnavailableException(String message) {
        super(message);
    }

    public AirlineUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
