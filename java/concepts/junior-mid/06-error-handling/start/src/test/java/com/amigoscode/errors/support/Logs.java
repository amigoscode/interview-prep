package com.amigoscode.errors.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;

/**
 * Catches what is logged while a test runs: everything this application logs (com.amigoscode.errors,
 * INFO and up, see logback-test.xml), and ERROR from anywhere else. Use it with try-with-resources.
 */
public final class Logs extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    private static final String APPLICATION = "com.amigoscode.errors";

    private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

    public static Logs capture() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logs logs = new Logs();
        logs.setContext(context);
        logs.start();
        context.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(logs);
        context.getLogger(APPLICATION).addAppender(logs);
        return logs;
    }

    @Override
    protected void append(ILoggingEvent event) {
        events.add(event);
    }

    public List<ILoggingEvent> all() {
        return List.copyOf(events);
    }

    public List<ILoggingEvent> errors() {
        return events.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    /** One line per event, for assertion messages: "ERROR c.a.e.ApiExceptionHandler: Request failed". */
    public String describe() {
        return events.stream()
                .map(event -> event.getLevel() + " " + event.getLoggerName() + ": " + event.getFormattedMessage()
                        + (event.getThrowableProxy() == null ? "" : " (with a stack trace)"))
                .toList().toString();
    }

    @Override
    public void close() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(this);
        context.getLogger(APPLICATION).detachAppender(this);
        stop();
    }
}
