package com.amigoscode.resilience.provider;

import java.net.SocketTimeoutException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Turns what RestClient throws into a {@link ProviderException} that says what kind of failure it
 * was. Nothing to change here: use it.
 *
 * <pre>
 *   ResourceAccessException caused by a SocketTimeoutException  -> ProviderTimeoutException
 *   ResourceAccessException (refused, reset, ...)                 -> ProviderUnavailableException
 *   HttpServerErrorException (5xx), and 429 Too Many Requests     -> ProviderUnavailableException
 *   HttpClientErrorException (any other 4xx)                      -> ProviderRejectedException
 * </pre>
 */
public final class ProviderErrors {

    private ProviderErrors() {
    }

    public static ProviderException translate(String dependency, RestClientException e) {
        if (e instanceof ResourceAccessException && e.getCause() instanceof SocketTimeoutException timeout) {
            return new ProviderTimeoutException(dependency, timeout);
        }
        if (e instanceof HttpServerErrorException || e instanceof HttpClientErrorException.TooManyRequests) {
            int status = ((RestClientResponseException) e).getStatusCode().value();
            return new ProviderUnavailableException(dependency, "The " + dependency + " provider answered " + status, e);
        }
        if (e instanceof HttpClientErrorException clientError) {
            int status = clientError.getStatusCode().value();
            return new ProviderRejectedException(dependency, status, "The " + dependency + " provider rejected the request with "
                    + status, e);
        }
        return new ProviderUnavailableException(dependency, "The " + dependency + " provider could not be reached ("
                + e.getMessage() + ")", e);
    }
}
