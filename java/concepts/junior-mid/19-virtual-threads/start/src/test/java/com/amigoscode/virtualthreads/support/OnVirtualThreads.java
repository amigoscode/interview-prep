package com.amigoscode.virtualthreads.support;

import org.springframework.test.context.TestPropertySource;

/**
 * Virtual threads on, whatever application.properties says, with a small connection pool (10) that
 * gives up quickly (500 ms), and no limit on airline calls that a test could run into.
 */
@TestPropertySource(properties = {
        "spring.threads.virtual.enabled=true",
        "spring.datasource.hikari.maximum-pool-size=10",
        "spring.datasource.hikari.connection-timeout=500",
        "fares.max-airline-calls=100"})
public abstract class OnVirtualThreads extends IntegrationTest {
}
