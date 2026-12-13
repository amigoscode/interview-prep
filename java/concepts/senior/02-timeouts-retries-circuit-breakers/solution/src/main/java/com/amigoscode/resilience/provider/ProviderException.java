package com.amigoscode.resilience.provider;

/**
 * A call to the provider did not give us an answer we can use. The subclasses say why, because the
 * reason decides what to do next: try again, stop trying, or tell the caller it was their mistake.
 */
public abstract class ProviderException extends RuntimeException {

    private final String dependency;

    protected ProviderException(String dependency, String message, Throwable cause) {
        super(message, cause);
        this.dependency = dependency;
    }

    /** "pricing" or "payments". */
    public String dependency() {
        return dependency;
    }
}
