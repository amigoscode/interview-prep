package com.amigoscode.resilience.pricing;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Asks the provider for a price: GET /prices/{sku}. */
@Component
public class PricingClient {

    private record ProviderPrice(String sku, long amountCents) {
    }

    private final RestClient http;

    public PricingClient(@Qualifier("pricingRestClient") RestClient http) {
        this.http = http;
    }

    // TODO Task 2: no timeout is set (see application.properties), so this waits as long as the
    //              provider does. And any failure leaves as whatever RestClient threw: a 500 for our caller.
    public Price price(String sku) {
        try {
            ProviderPrice price = http.get()
                    .uri("/prices/{sku}", sku)
                    .retrieve()
                    .body(ProviderPrice.class);
            return Price.fresh(sku, price.amountCents());
        } catch (HttpClientErrorException.NotFound e) {
            throw new UnknownProductException(sku, e);
        }
    }
}
