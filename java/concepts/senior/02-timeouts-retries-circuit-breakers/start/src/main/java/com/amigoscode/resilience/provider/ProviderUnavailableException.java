package com.amigoscode.resilience.provider;

/**
 * The provider answered with a 5xx or a 429, or could not be reached at all. Usually temporary, so
 * usually worth one more try.
 */
public class ProviderUnavailableException extends ProviderException {

    public ProviderUnavailableException(String dependency, String message, Throwable cause) {
        super(dependency, message, cause);
    }
}
