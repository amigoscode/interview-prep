package com.amigoscode.virtualthreads.threads;

import java.util.concurrent.Executor;
import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Looks inside Tomcat: which executor runs the requests, and, for a pool of platform threads, how
 * many threads it has and how many requests are waiting in its queue. Used by the demo, inspect
 * and the tests. Nothing to change here.
 */
@Component
public class ServerThreads {

    private final ApplicationContext context;

    public ServerThreads(ApplicationContext context) {
        this.context = context;
    }

    /** The executor Tomcat hands every request to. */
    public Executor executor() {
        WebServer server = ((WebServerApplicationContext) context).getWebServer();
        return ((TomcatWebServer) server).getTomcat().getConnector().getProtocolHandler().getExecutor();
    }

    /** True when Tomcat starts a new virtual thread for every request. */
    public boolean virtual() {
        return !(executor() instanceof ThreadPoolExecutor);
    }

    /** Requests Tomcat has read and could not hand to a thread yet: every pooled thread is busy. */
    public int queued() {
        return executor() instanceof ThreadPoolExecutor pool ? pool.getQueue().size() : 0;
    }

    /** Pooled platform threads that are serving a request right now. 0 for virtual threads. */
    public int busyThreads() {
        return executor() instanceof ThreadPoolExecutor pool ? pool.getActiveCount() : 0;
    }

    /** One line for people: what kind of executor this is. */
    public String describe() {
        Executor executor = executor();
        if (executor instanceof ThreadPoolExecutor pool) {
            return "ThreadPoolExecutor: a pool of at most " + pool.getMaximumPoolSize()
                    + " platform threads, then a queue";
        }
        return executor.getClass().getSimpleName() + ": a new virtual thread for every request, no limit";
    }
}
