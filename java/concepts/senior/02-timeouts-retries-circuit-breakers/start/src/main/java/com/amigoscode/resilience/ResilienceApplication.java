package com.amigoscode.resilience;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.resilience.annotation.EnableResilientMethods;

/**
 * A checkout service. It asks a provider for prices and takes payments through it, over HTTP. This
 * project is about what happens to this service when that provider is slow or down.
 */
@SpringBootApplication
// Turns on Spring Framework 7's @Retryable and @ConcurrencyLimit (org.springframework.resilience.annotation).
@EnableResilientMethods
public class ResilienceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ResilienceApplication.class, args);
    }
}
