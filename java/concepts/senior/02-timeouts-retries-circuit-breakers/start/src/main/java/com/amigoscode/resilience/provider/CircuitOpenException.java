package com.amigoscode.resilience.provider;

/**
 * The circuit breaker is open: recent calls to the provider failed, so this call was not even sent.
 * It failed in microseconds and cost the provider nothing.
 */
public class CircuitOpenException extends ProviderException {

    public CircuitOpenException(String dependency, Throwable cause) {
        super(dependency, "The " + dependency + " provider is failing, so the call was not sent (circuit open)", cause);
    }
}
