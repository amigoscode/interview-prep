package com.amigoscode.tenancy.domain;

/**
 * Thrown when something tries to change an application after referencing has run. A caller can catch
 * this one type to tell "too late" apart from bad input ({@link IllegalArgumentException}) or misuse
 * ({@link IllegalStateException}), for example to answer HTTP 409 instead of 400.
 */
public class ApplicationLockedException extends RuntimeException {

    public ApplicationLockedException(final String message) {
        super(message);
    }
}
