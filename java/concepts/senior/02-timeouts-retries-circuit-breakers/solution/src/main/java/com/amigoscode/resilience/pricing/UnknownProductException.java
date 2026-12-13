package com.amigoscode.resilience.pricing;

import com.amigoscode.resilience.provider.ProviderRejectedException;

/** The provider answered 404: it has no price for this product. A 404 for our caller too. */
public class UnknownProductException extends ProviderRejectedException {

    public UnknownProductException(String sku, Throwable cause) {
        super("pricing", 404, "Unknown product: " + sku, cause);
    }
}
