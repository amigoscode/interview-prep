package com.amigoscode.virtualthreads.pinning;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingStream;

/**
 * Which kinds of blocking pin a virtual thread to its carrier, on the JVM you are running. Each
 * case starts some virtual threads that all block for the same time, and JFR records every
 * jdk.VirtualThreadPinned event while they run. Used by ./demo --scenario pinning. Nothing to
 * change here.
 */
public final class PinningLab {

    /** One case: how many pinned events JFR saw, the reasons it gave, and how long the case took. */
    public record Result(String name, int threads, int pinnedEvents, List<String> reasons, long millis, String unavailable) {
    }

    private static volatile long callbackSleepMillis;
    private static volatile long staticInitSleepMillis;

    private PinningLab() {
    }

    public static List<Result> run(int threads, long blockMillis) {
        warmUp();
        List<Result> results = new ArrayList<>();
        results.add(measure("synchronized, Thread.sleep inside", threads, () -> {
            Object lock = new Object();
            synchronized (lock) {
                sleep(blockMillis);
            }
        }));
        results.add(measure("synchronized, Object.wait inside", threads, () -> {
            Object lock = new Object();
            synchronized (lock) {
                try {
                    lock.wait(blockMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }));
        results.add(measure("ReentrantLock, Thread.sleep inside", threads, () -> {
            ReentrantLock lock = new ReentrantLock();
            lock.lock();
            try {
                sleep(blockMillis);
            } finally {
                lock.unlock();
            }
        }));
        staticInitSleepMillis = blockMillis; // not a field of SlowStaticInit: writing one would initialize the class
        results.add(measure("Thread.sleep inside a static initializer", threads, SlowStaticInit::touch));
        Optional<MethodHandle> qsort = qsort();
        if (qsort.isPresent()) {
            callbackSleepMillis = blockMillis;
            results.add(measure("Thread.sleep in a callback from native code", threads, () -> sortTwoInts(qsort.get())));
        } else {
            results.add(new Result("Thread.sleep in a callback from native code", threads, 0, List.of(), 0,
                    "qsort from the C library is not available on this platform"));
        }
        return results;
    }

    /** The class initializer runs once, on the first thread that touches the class. It blocks. */
    static final class SlowStaticInit {

        static {
            sleep(staticInitSleepMillis);
        }

        static void touch() {
        }
    }

    /** Runs {@code task} once on each of {@code threads} virtual threads, all at the same moment, and records pinning. */
    private static Result measure(String name, int threads, Runnable task) {
        List<RecordedEvent> events = new CopyOnWriteArrayList<>();
        long millis;
        try (RecordingStream jfr = new RecordingStream()) {
            jfr.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO).withStackTrace();
            jfr.onEvent("jdk.VirtualThreadPinned", events::add);
            jfr.startAsync();
            millis = runOnVirtualThreads(threads, task);
            jfr.stop();
        }
        List<String> reasons = events.stream()
                .map(event -> event.hasField("pinnedReason") ? event.getString("pinnedReason") : "(no reason given by this JVM)")
                .map(reason -> reason.replace(PinningLab.class.getName() + "$", ""))
                .distinct()
                .toList();
        return new Result(name, threads, events.size(), reasons, millis, null);
    }

    private static long runOnVirtualThreads(int threads, Runnable task) {
        CountDownLatch go = new CountDownLatch(1);
        long startedAt;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                executor.submit(() -> {
                    go.await();
                    task.run();
                    return null;
                });
            }
            startedAt = System.nanoTime();
            go.countDown();
        }
        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    /**
     * The first time the JDK runs this code it loads and initializes some of its own classes, and
     * that can pin for a moment. Run everything once, unrecorded, so the cases only show themselves.
     */
    private static void warmUp() {
        Object lock = new Object();
        ReentrantLock reentrantLock = new ReentrantLock();
        runOnVirtualThreads(4, () -> {
            synchronized (lock) {
                sleep(1);
            }
            reentrantLock.lock();
            try {
                sleep(1);
            } finally {
                reentrantLock.unlock();
            }
        });
        qsort().ifPresent(handle -> {
            callbackSleepMillis = 0;
            runOnVirtualThreads(2, () -> sortTwoInts(handle));
        });
    }

    private static Optional<MethodHandle> qsort() {
        try {
            Linker linker = Linker.nativeLinker();
            return linker.defaultLookup().find("qsort").map(address -> linker.downcallHandle(address,
                    FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Calls C's qsort on two ints. qsort calls back into {@link #compare}, which sleeps. */
    private static void sortTwoInts(MethodHandle qsort) {
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            MethodHandle compare = MethodHandles.lookup().findStatic(PinningLab.class, "compare",
                    MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class));
            MemorySegment callback = linker.upcallStub(compare, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS.withTargetLayout(ValueLayout.JAVA_INT),
                    ValueLayout.ADDRESS.withTargetLayout(ValueLayout.JAVA_INT)), arena);
            MemorySegment numbers = arena.allocateFrom(ValueLayout.JAVA_INT, 2, 1);
            qsort.invokeExact(numbers, 2L, ValueLayout.JAVA_INT.byteSize(), callback);
        } catch (Throwable e) {
            throw new IllegalStateException("Calling qsort failed", e);
        }
    }

    private static int compare(MemorySegment a, MemorySegment b) {
        sleep(callbackSleepMillis);
        return Integer.compare(a.get(ValueLayout.JAVA_INT, 0), b.get(ValueLayout.JAVA_INT, 0));
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
