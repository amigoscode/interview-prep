package com.amigoscode.resilience.provider;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * The two RestClients that talk to the provider. Both start from the RestClient.Builder Spring Boot
 * builds, so the spring.http.clients.* settings in application.properties (factory, timeouts) apply
 * to them. In real life the base URL is a property; here it is the fake provider's random port.
 */
@Configuration
public class ProviderClients {

    @Bean
    RestClient pricingRestClient(RestClient.Builder builder, FakeProvider provider) {
        return builder.baseUrl(provider.baseUri().toString()).build();
    }

    @Bean
    RestClient paymentsRestClient(RestClient.Builder builder, FakeProvider provider) {
        return builder.baseUrl(provider.baseUri().toString())
                // TODO Task 3: a retry layer nobody sees: every payment call is sent up to 3 times.
                .requestInterceptor(new RetryEverythingInterceptor())
                .build();
    }
}
