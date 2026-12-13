package com.amigoscode.observability.async;

import org.springframework.boot.task.SimpleAsyncTaskExecutorBuilder;
import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.core.task.TaskDecorator;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The two executors OrderService hands work to. Both are built with the builders Boot
 * auto-configures, so both get the TaskDecorator beans, like the @Async executor does.
 */
@Configuration
class ExecutorsConfig {

    /** A pool of 4 platform threads, named pricing-1 to pricing-4. */
    @Bean
    ThreadPoolTaskExecutor pricingExecutor(ThreadPoolTaskExecutorBuilder builder) {
        return builder.corePoolSize(4).maxPoolSize(4).threadNamePrefix("pricing-").build();
    }

    /** A new virtual thread for every task, named fraud-check-1, fraud-check-2, ... */
    @Bean
    SimpleAsyncTaskExecutor fraudCheckExecutor(SimpleAsyncTaskExecutorBuilder builder) {
        return builder.virtualThreads(true).threadNamePrefix("fraud-check-").build();
    }

    /**
     * Copies the current observation (and with it the current span) to the worker thread, through
     * Micrometer's context-propagation library. MdcTaskDecorator copies log fields; this one copies
     * the trace context, so a span started on the worker is a child of the request's span instead of
     * the root of a new trace. Boot 4 does not define this bean for you.
     */
    @Bean
    TaskDecorator contextPropagatingTaskDecorator() {
        return new ContextPropagatingTaskDecorator();
    }
}
