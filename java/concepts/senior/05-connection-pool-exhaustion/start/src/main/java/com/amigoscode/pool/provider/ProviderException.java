package com.amigoscode.pool.provider;

/** The provider did not give a usable answer. */
public class ProviderException extends RuntimeException {

    public ProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
