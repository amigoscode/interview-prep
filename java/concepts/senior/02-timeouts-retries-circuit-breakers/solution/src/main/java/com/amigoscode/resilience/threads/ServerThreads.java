package com.amigoscode.resilience.threads;

import org.apache.tomcat.util.threads.ThreadPoolExecutor;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Looks inside Tomcat's request thread pool: how big it is, how many threads are busy, and how many
 * requests are waiting in its queue because every thread is busy. Nothing to change here.
 */
@Component
public class ServerThreads {

    private final ApplicationContext context;

    public ServerThreads(ApplicationContext context) {
        this.context = context;
    }

    private ThreadPoolExecutor pool() {
        WebServer server = ((WebServerApplicationContext) context).getWebServer();
        return (ThreadPoolExecutor) ((TomcatWebServer) server).getTomcat().getConnector().getProtocolHandler().getExecutor();
    }

    /** server.tomcat.threads.max */
    public int maxThreads() {
        return pool().getMaximumPoolSize();
    }

    /** Threads serving a request right now. */
    public int busy() {
        return pool().getActiveCount();
    }

    /** Requests Tomcat has read and could not hand to a thread yet. */
    public int queued() {
        return pool().getQueue().size();
    }
}
