package com.amigoscode.sqsvisibility.sqs;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import software.amazon.awssdk.core.interceptor.Context;
import software.amazon.awssdk.core.interceptor.ExecutionAttribute;
import software.amazon.awssdk.core.interceptor.ExecutionAttributes;
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

/**
 * Counts every call the application makes to SQS, by operation name. On real SQS every one of them
 * is a billed request, including a receive that comes back empty. Plugged into the SqsClient as an
 * SDK execution interceptor, so nothing in the worker has to remember to count.
 */
public class SqsCallCounter implements ExecutionInterceptor {

    private static final ExecutionAttribute<Boolean> WAITING = new ExecutionAttribute<>("receive-waiting");

    private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final AtomicInteger emptyReceives = new AtomicInteger();
    private final AtomicInteger receivesInFlight = new AtomicInteger();
    private final AtomicReference<ReceiveMessageRequest> lastReceive = new AtomicReference<>();

    @Override
    public void beforeTransmission(Context.BeforeTransmission context, ExecutionAttributes attributes) {
        if (context.request() instanceof ReceiveMessageRequest request) {
            lastReceive.set(request);
            if (attributes.getAttribute(WAITING) == null) {
                attributes.putAttribute(WAITING, true);
                receivesInFlight.incrementAndGet();
            }
        }
    }

    @Override
    public void afterExecution(Context.AfterExecution context, ExecutionAttributes attributes) {
        String operation = operation(context.request().getClass().getSimpleName());
        calls.computeIfAbsent(operation, ignored -> new AtomicInteger()).incrementAndGet();
        stopWaiting(attributes);
        if (context.response() instanceof ReceiveMessageResponse response) {
            if (!response.hasMessages() || response.messages().isEmpty()) {
                emptyReceives.incrementAndGet();
            }
        }
    }

    @Override
    public void onExecutionFailure(Context.FailedExecution context, ExecutionAttributes attributes) {
        String operation = operation(context.request().getClass().getSimpleName());
        calls.computeIfAbsent(operation + " (failed)", ignored -> new AtomicInteger()).incrementAndGet();
        stopWaiting(attributes);
    }

    private void stopWaiting(ExecutionAttributes attributes) {
        if (Boolean.TRUE.equals(attributes.getAttribute(WAITING))) {
            attributes.putAttribute(WAITING, false);
            receivesInFlight.decrementAndGet();
        }
    }

    /** Calls of one operation that succeeded, for example "ReceiveMessage" or "DeleteMessageBatch". */
    public int count(String operation) {
        AtomicInteger count = calls.get(operation);
        return count == null ? 0 : count.get();
    }

    /** ReceiveMessage calls that came back with no messages. */
    public int emptyReceives() {
        return emptyReceives.get();
    }

    /** ReceiveMessage calls that have been sent and not answered yet: a long poll that is waiting. */
    public int receivesInFlight() {
        return receivesInFlight.get();
    }

    /** The last ReceiveMessage request that was sent, or null. */
    public ReceiveMessageRequest lastReceive() {
        return lastReceive.get();
    }

    /** Every operation and how often it was called, sorted by name. */
    public Map<String, Integer> snapshot() {
        Map<String, Integer> snapshot = new TreeMap<>();
        calls.forEach((operation, count) -> snapshot.put(operation, count.get()));
        return snapshot;
    }

    public void reset() {
        calls.clear();
        emptyReceives.set(0);
        receivesInFlight.set(0);
        lastReceive.set(null);
    }

    private static String operation(String requestClass) {
        return requestClass.endsWith("Request") ? requestClass.substring(0, requestClass.length() - "Request".length()) : requestClass;
    }
}
