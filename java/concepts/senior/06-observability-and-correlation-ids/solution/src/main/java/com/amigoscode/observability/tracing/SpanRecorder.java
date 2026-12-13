package com.amigoscode.observability.tracing;

import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * Keeps every finished span in memory. Nothing to change here.
 *
 * In production the spans go to a collector (an OpenTelemetry Collector, Jaeger, Zipkin, Tempo...)
 * and you look at the trace in its UI. This project has no collector, so this SpanProcessor plays
 * its part: Boot adds every SpanProcessor bean to the OpenTelemetry SDK. It records a span as soon
 * as it ends, on the thread that ends it, so nothing waits for a batch.
 */
@Component
public class SpanRecorder implements SpanProcessor {

    private final List<SpanData> spans = new CopyOnWriteArrayList<>();

    @Override
    public void onStart(Context parentContext, ReadWriteSpan span) {
    }

    @Override
    public boolean isStartRequired() {
        return false;
    }

    @Override
    public void onEnd(ReadableSpan span) {
        spans.add(span.toSpanData());
    }

    @Override
    public boolean isEndRequired() {
        return true;
    }

    public List<SpanData> spans() {
        return List.copyOf(spans);
    }

    /** The spans of one trace, oldest first. */
    public List<SpanData> trace(String traceId) {
        return spans.stream()
                .filter(span -> span.getTraceId().equals(traceId))
                .sorted(Comparator.comparingLong(SpanData::getStartEpochNanos))
                .toList();
    }

    public void clear() {
        spans.clear();
    }
}
