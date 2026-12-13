package com.amigoscode.errors.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.LoggerFactory;

/**
 * Catches what the application writes to its log, so the demo and inspect tools can show it next
 * to each response instead of letting it scroll past. WARN and ERROR from everything, INFO and up
 * from this application's own classes.
 */
final class LogCapture extends AppenderBase<ILoggingEvent> {

    private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

    static LogCapture install() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        root.detachAndStopAllAppenders();
        root.setLevel(Level.WARN);
        context.getLogger("com.amigoscode.errors").setLevel(Level.INFO);
        LogCapture capture = new LogCapture();
        capture.setContext(context);
        capture.start();
        root.addAppender(capture);
        return capture;
    }

    @Override
    protected void append(ILoggingEvent event) {
        events.add(event);
    }

    /** Everything logged since the last call. */
    List<ILoggingEvent> drain() {
        List<ILoggingEvent> copy = new ArrayList<>(events);
        events.clear();
        return copy;
    }

    /** org.springframework.web.servlet.PageNotFound becomes o.s.w.servlet.PageNotFound. */
    static String shorten(String loggerName) {
        String[] parts = loggerName.split("\\.");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            out.append(i < parts.length - 2 ? parts[i].substring(0, 1) : parts[i]);
            if (i < parts.length - 1) {
                out.append('.');
            }
        }
        return out.toString();
    }

    /** "ERROR c.a.errors.ApiExceptionHandler: Request failed (+ stack trace, 87 lines)" */
    static String describe(ILoggingEvent event) {
        String logger = shorten(event.getLoggerName());
        String message = event.getFormattedMessage().lines().findFirst().orElse("").strip();
        if (message.length() > 90) {
            message = message.substring(0, 90) + "...";
        }
        IThrowableProxy thrown = event.getThrowableProxy();
        String trace = thrown == null ? ""
                : " (+ stack trace, " + ThrowableProxyUtil.asString(thrown).lines().count() + " lines)";
        return String.format("%-5s %s: %s%s", event.getLevel(), logger, message, trace);
    }

    static void print(List<ILoggingEvent> logged) {
        if (logged.isEmpty()) {
            System.out.println("  In the log: nothing");
        } else {
            System.out.println("  In the log:");
            logged.forEach(event -> System.out.println("     " + describe(event)));
        }
        System.out.println();
    }

    /** "ERROR + trace", "WARN", "-": the strongest entry of a list, for the inspect table. */
    static String strongest(List<ILoggingEvent> logged) {
        Level top = null;
        for (ILoggingEvent event : logged) {
            if (top == null || event.getLevel().isGreaterOrEqual(top)) {
                top = event.getLevel();
            }
        }
        if (top == null) {
            return "-";
        }
        boolean trace = logged.stream().anyMatch(event -> event.getThrowableProxy() != null);
        return top + (trace ? " + trace" : "");
    }

    static boolean hasError(List<ILoggingEvent> logged) {
        return logged.stream().anyMatch(event -> event.getLevel() == Level.ERROR);
    }
}
