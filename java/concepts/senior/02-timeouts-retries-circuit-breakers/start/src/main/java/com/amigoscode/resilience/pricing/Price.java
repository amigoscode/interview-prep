package com.amigoscode.resilience.pricing;

/**
 * A price shown to a customer. {@code source} is "provider" for a fresh price and "cache" for the
 * last price we saw, served because the provider could not answer (Task 6). The UI can then say
 * "price may have changed".
 */
public record Price(String sku, long amountCents, String source) {

    public static Price fresh(String sku, long amountCents) {
        return new Price(sku, amountCents, "provider");
    }

    public Price fromCache() {
        return new Price(sku, amountCents, "cache");
    }
}
