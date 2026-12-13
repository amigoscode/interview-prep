package com.amigoscode.pool.provider;

import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Asks the provider what it costs to send a parcel. Blocks until it answers. Nothing to change here. */
@Component
public class ShippingClient {

    private final RestClient http;

    public ShippingClient(@Qualifier("providerRestClient") RestClient http) {
        this.http = http;
    }

    public ShippingQuote quote(int weightGrams) {
        try {
            return http.post()
                    .uri("/shipping-quotes")
                    .body(Map.of("weightGrams", weightGrams))
                    .retrieve()
                    .body(ShippingQuote.class);
        } catch (RestClientException e) {
            throw new ProviderException("The shipping provider did not answer: " + e.getMessage(), e);
        }
    }
}
