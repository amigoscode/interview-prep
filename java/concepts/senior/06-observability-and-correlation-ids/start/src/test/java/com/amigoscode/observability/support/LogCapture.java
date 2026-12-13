package com.amigoscode.observability.support;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.encoder.Encoder;
import ch.qos.logback.core.read.ListAppender;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.slf4j.LoggerFactory;

/**
 * A Logback ListAppender on the root logger: every log event of the application, from every
 * thread, ends up in this list while a test runs.
 *
 * Two things a plain ListAppender does not do:
 *   - it freezes the MDC of the event at the moment it is logged, on the thread that logs it
 *     (a LoggingEvent otherwise reads the MDC later, when someone first asks for it, from whatever
 *     thread asks);
 *   - it also keeps the text the console would have printed, by running the event through the
 *     encoder of Boot's CONSOLE appender: the log pattern, or the JSON format.
 */
public final class LogCapture extends ListAppender<ILoggingEvent> {

    /** One captured log event, and the text of it as the console prints it. */
    public record Line(ILoggingEvent event, String text) {

        public String requestId() {
            return event.getMDCPropertyMap().get("requestId");
        }

        public String orderId() {
            return event.getMDCPropertyMap().get("orderId");
        }

        public String traceId() {
            return event.getMDCPropertyMap().get("traceId");
        }

        public String thread() {
            return event.getThreadName();
        }

        public String logger() {
            return event.getLoggerName();
        }

        public String message() {
            return event.getFormattedMessage();
        }

        @Override
        public String toString() {
            return "[" + thread() + "] " + logger() + " requestId=" + requestId() + " traceId=" + traceId()
                    + ": " + message();
        }
    }

    private final Encoder<ILoggingEvent> console;
    private final List<Line> lines = new ArrayList<>();

    private LogCapture(Encoder<ILoggingEvent> console) {
        this.console = console;
    }

    /** Attaches a new capture to the root logger. */
    public static LogCapture onRootLogger() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Appender<ILoggingEvent> appender = root.getAppender("CONSOLE");
        Encoder<ILoggingEvent> encoder = appender instanceof OutputStreamAppender<ILoggingEvent> stream
                ? stream.getEncoder() : null;
        LogCapture capture = new LogCapture(encoder);
        capture.setContext(context);
        capture.start();
        root.addAppender(capture);
        return capture;
    }

    @Override
    public void stop() {
        ((LoggerContext) getContext()).getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(this);
        super.stop();
    }

    @Override
    protected void append(ILoggingEvent event) {      // AppenderBase calls this under its lock
        event.prepareForDeferredProcessing();         // freezes the MDC and the message, on the logging thread
        super.append(event);
        String text = console == null ? event.getFormattedMessage()
                : new String(console.encode(event), StandardCharsets.UTF_8);
        lines.add(new Line(event, text));
    }

    /** Every line captured so far. */
    public synchronized List<Line> lines() {
        return List.copyOf(lines);
    }

    /** The lines written by the application itself: its own classes and the payment service. */
    public List<Line> applicationLines() {
        return lines(line -> line.logger().startsWith("com.amigoscode.observability")
                || line.logger().equals("payment-service"));
    }

    /** The lines written by one class, or by the logger with that name. */
    public List<Line> from(Class<?> type) {
        return lines(line -> line.logger().equals(type.getName()));
    }

    public List<Line> from(String loggerName) {
        return lines(line -> line.logger().equals(loggerName));
    }

    public List<Line> lines(Predicate<Line> filter) {
        return lines().stream().filter(filter).toList();
    }
}
