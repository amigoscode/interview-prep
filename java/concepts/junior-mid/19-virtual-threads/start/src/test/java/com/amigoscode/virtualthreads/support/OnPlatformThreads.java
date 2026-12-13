package com.amigoscode.virtualthreads.support;

import org.springframework.test.context.TestPropertySource;

/**
 * The application as it was before virtual threads, whatever application.properties says: Tomcat's
 * pool of 20 platform threads. The connection timeout is long, so nothing times out while a test
 * holds every thread on purpose.
 */
@TestPropertySource(properties = {
        "spring.threads.virtual.enabled=false",
        "spring.datasource.hikari.connection-timeout=30000"})
public abstract class OnPlatformThreads extends IntegrationTest {
}
