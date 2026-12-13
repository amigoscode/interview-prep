package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 1. Passes on purpose: the size of the pool every request shares, /actuator/health included. */
@Tag("task1")
class ThreadPoolIT extends IntegrationTest {

    @Test
    @DisplayName("Tomcat serves every request, /actuator/health included, from one pool of 10 threads")
    void tenThreads() {
        assertThat(server.maxThreads()).as("server.tomcat.threads.max").isEqualTo(10);
        assertThat(get("/actuator/health").status()).as("GET /actuator/health with nothing going on").isEqualTo(200);
    }
}
