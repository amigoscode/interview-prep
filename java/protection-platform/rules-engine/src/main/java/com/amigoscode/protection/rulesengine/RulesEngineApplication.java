package com.amigoscode.protection.rulesengine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The Underwriting Rules Engine: given one applicant and one insurer, it decides whether that
 * insurer accepts them and at what standard price.
 *
 * <p>Another team owns this service. Treat it as an external system: read it to understand what it
 * returns, but do not change it.
 */
@SpringBootApplication
public class RulesEngineApplication {

    public static void main(String[] args) {
        SpringApplication.run(RulesEngineApplication.class, args);
    }
}
