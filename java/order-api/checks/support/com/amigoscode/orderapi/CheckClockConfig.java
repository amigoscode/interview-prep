package com.amigoscode.orderapi;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Instant;

/**
 * Replaces the application's Clock bean with a CheckClock for the checks that import it, so they
 * can freeze and move time. Your code gets it wherever it injects a {@code Clock}.
 */
@TestConfiguration
public class CheckClockConfig {

    @Bean
    @Primary
    CheckClock checkClock() {
        return new CheckClock(Instant.parse("2026-09-30T12:00:00Z"));
    }
}
