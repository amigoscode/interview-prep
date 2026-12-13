package com.amigoscode.observability.async;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The two executors OrderService hands work to.
 *
 * TODO Task 3: the work handed to them loses the request id.
 */
@Configuration
class ExecutorsConfig {

    /** A pool of 4 platform threads, named pricing-1 to pricing-4. */
    @Bean(destroyMethod = "shutdown")
    ExecutorService pricingExecutor() {
        return Executors.newFixedThreadPool(4, Thread.ofPlatform().name("pricing-", 1).factory());
    }

    /** A new virtual thread for every task, named fraud-check-1, fraud-check-2, ... */
    @Bean(destroyMethod = "close")
    ExecutorService fraudCheckExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("fraud-check-", 1).factory());
    }
}
