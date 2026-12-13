package com.amigoscode.observability.demo;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.AppenderBase;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.encoder.Encoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * Takes the place of the console while the demo runs. Every log event is turned into text by the
 * encoder of Boot's CONSOLE appender, so what is recorded is exactly what the console would have
 * printed: the log pattern from application.properties, or the JSON format. The demo then prints
 * a part of it, and counts what is in it.
 */
final class LogRecorder extends AppenderBase<ILoggingEvent> {

    /** One log event: the event itself (thread, logger, MDC) and the text the console would print. */
    record Line(ILoggingEvent event, String text) {

        String mdc(String key) {
            return event.getMDCPropertyMap().get(key);
        }

        String logger() {
            return event.getLoggerName();
        }

        String thread() {
            return event.getThreadName();
        }

        /** The first line of the text: a log event with a stack trace prints many lines. */
        String firstLine() {
            String text = this.text.stripTrailing();
            int newline = text.indexOf('\n');
            return newline < 0 ? text : text.substring(0, newline);
        }

        /**
         * How the demo shows the line: as printed, or, for a JSON line (too long to read in a
         * terminal), a few of its fields: {json} level [thread] requestId=... message.
         */
        String shown() {
            if (!text.startsWith("{")) {
                return firstLine();
            }
            String requestId = mdc("requestId");
            return "{json} " + event.getLevel() + " [" + event.getThreadName() + "] "
                    + (requestId == null ? "" : "requestId=" + requestId + " ") + event.getFormattedMessage();
        }

        int printedLines() {
            return (int) text.stripTrailing().lines().count();
        }
    }

    private final Encoder<ILoggingEvent> console;
    private final List<Line> lines = new ArrayList<>();

    private LogRecorder(Encoder<ILoggingEvent> console) {
        this.console = console;
    }

    /** Unplugs the console and records instead. */
    @SuppressWarnings("unchecked")
    static LogRecorder replaceTheConsole() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Appender<ILoggingEvent> appender = root.getAppender("CONSOLE");
        if (!(appender instanceof OutputStreamAppender<?> stream)) {
            throw new IllegalStateException("No CONSOLE appender on the root logger. Is there a logback.xml?");
        }
        LogRecorder recorder = new LogRecorder(((OutputStreamAppender<ILoggingEvent>) stream).getEncoder());
        recorder.setContext(context);
        recorder.start();
        root.detachAppender(appender);
        root.addAppender(recorder);
        return recorder;
    }

    @Override
    protected void append(ILoggingEvent event) {           // AppenderBase holds its lock here
        event.prepareForDeferredProcessing();              // keep this thread's MDC with the event
        lines.add(new Line(event, new String(console.encode(event), StandardCharsets.UTF_8)));
    }

    synchronized List<Line> lines() {
        return List.copyOf(lines);
    }

    synchronized void clear() {
        lines.clear();
    }
}
