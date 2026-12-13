package com.amigoscode.resilience.provider;

/**
 * The provider answered, and said no: a 4xx. Sending the same request again gets the same answer, so
 * it is never retried, and it says nothing about the provider's health.
 */
public class ProviderRejectedException extends ProviderException {

    private final int status;

    public ProviderRejectedException(String dependency, int status, String message, Throwable cause) {
        super(dependency, message, cause);
        this.status = status;
    }

    /** The status the provider answered with. */
    public int status() {
        return status;
    }
}
