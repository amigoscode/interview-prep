package com.amigoscode.resilience.provider;

/**
 * The provider did not answer in time: the connect or the read timeout ran out. We do not know what
 * happened on its side. For a GET that is harmless. For a payment it means the money may have moved.
 */
public class ProviderTimeoutException extends ProviderException {

    public ProviderTimeoutException(String dependency, Throwable cause) {
        super(dependency, "The " + dependency + " provider did not answer in time (" + cause.getMessage() + ")", cause);
    }
}
