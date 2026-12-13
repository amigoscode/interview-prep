package com.amigoscode.observability.async;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

/**
 * The MDC is a ThreadLocal: a task that runs on another thread starts with that thread's MDC, not
 * with ours. This decorator copies the MDC of the thread that SUBMITS a task into the thread that
 * RUNS it, and puts the worker's own MDC back afterwards, so a pool thread never keeps a request id
 * that is not its own.
 *
 * Boot applies every TaskDecorator bean to the executors it builds: the @Async executor, and any
 * executor made with Boot's ThreadPoolTaskExecutorBuilder or SimpleAsyncTaskExecutorBuilder (see
 * ExecutorsConfig). With more than one TaskDecorator bean, Boot chains them in @Order order.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> submitter = MDC.getCopyOfContextMap();     // runs on the submitting thread
        return () -> {                                                 // runs on the worker thread
            Map<String, String> worker = MDC.getCopyOfContextMap();
            replaceMdc(submitter);
            try {
                task.run();
            } finally {
                replaceMdc(worker);
            }
        };
    }

    private static void replaceMdc(Map<String, String> context) {
        if (context == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }
}
