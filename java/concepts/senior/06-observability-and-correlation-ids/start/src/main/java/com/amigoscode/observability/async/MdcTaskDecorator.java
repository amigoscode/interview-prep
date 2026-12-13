package com.amigoscode.observability.async;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

/**
 * A TaskDecorator wraps every task an executor is given, at the moment it is submitted.
 *
 * Boot applies every TaskDecorator bean to the executors it builds: the @Async executor, and any
 * executor made with Boot's ThreadPoolTaskExecutorBuilder or SimpleAsyncTaskExecutorBuilder. With
 * more than one TaskDecorator bean, Boot chains them in @Order order.
 *
 * TODO Task 3: make the task run with the MDC of the thread that submitted it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable task) {
        return task;
    }
}
