package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 8. Plain Java, no Spring. JFR records a jdk.VirtualThreadPinned event every time a virtual
 * thread blocks while it cannot unmount. These tests record those events in this JVM while a virtual
 * thread blocks in different ways. They pass from the start: they document Java 25.
 */
@Tag("task8")
class PinningTest {

    private static final Object LOCK = new Object();

    /** Not a field of SlowToInitialize: reading one from the test thread would wait for its initializer. */
    private static final CountDownLatch STATIC_INIT_GATE = new CountDownLatch(1);

    @Test
    @DisplayName("Java 25: a virtual thread that blocks inside synchronized is not pinned (JEP 491, since Java 24)")
    void synchronizedDoesNotPin() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        Runnable blockInsideSynchronized = () -> {
            synchronized (LOCK) {
                block(gate);
            }
        };
        warmUp();

        List<RecordedEvent> pinned = record(() -> {
            Thread holder = Thread.ofVirtual().start(blockInsideSynchronized);
            Thread waiter = Thread.ofVirtual().start(blockInsideSynchronized); // has to wait for the monitor
            waitUntilBlocked(holder, waiter);
            gate.countDown();
            join(holder, waiter);
        });

        assertThat(pinned).as("pinned events while two virtual threads block inside and in front of synchronized").isEmpty();
    }

    @Test
    @DisplayName("Java 25: Object.wait() inside synchronized does not pin either")
    void objectWaitDoesNotPin() throws Exception {
        Object monitor = new Object();
        boolean[] ready = {false};
        Runnable waitForReady = () -> {
            synchronized (monitor) {
                while (!ready[0]) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        };

        List<RecordedEvent> pinned = record(() -> {
            Thread waiter = Thread.ofVirtual().start(waitForReady);
            waitUntilBlocked(waiter);
            synchronized (monitor) {
                ready[0] = true;
                monitor.notifyAll();
            }
            join(waiter);
        });

        assertThat(pinned).as("pinned events while a virtual thread waits in Object.wait()").isEmpty();
    }

    @Test
    @DisplayName("Java 25: a virtual thread that blocks inside a static initializer is still pinned")
    void blockingInAStaticInitializerPins() throws Exception {
        List<RecordedEvent> pinned = record(() -> {
            Thread first = Thread.ofVirtual().start(SlowToInitialize::touch);
            waitUntilBlocked(first);
            STATIC_INIT_GATE.countDown();
            join(first);
        });

        assertThat(pinned).as("pinned events while a virtual thread blocks in a static initializer").isNotEmpty();
        assertThat(pinned.getFirst().getString("pinnedReason")).as("the reason JFR gives").contains("<clinit>");
    }

    /** Its static initializer blocks until the test opens the gate. Used by one test only: a class is initialized once. */
    static final class SlowToInitialize {

        static {
            PinningTest.block(STATIC_INIT_GATE);
        }

        static void touch() {
        }
    }

    /** Records the jdk.VirtualThreadPinned events of this test class's threads while {@code work} runs. */
    private static List<RecordedEvent> record(ThrowingRunnable work) throws Exception {
        List<RecordedEvent> events = new CopyOnWriteArrayList<>();
        try (RecordingStream jfr = new RecordingStream()) {
            jfr.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO).withStackTrace();
            jfr.onEvent("jdk.VirtualThreadPinned", events::add);
            jfr.startAsync();
            work.run();
            jfr.stop();
        }
        return events.stream().filter(PinningTest::fromThisTest).toList();
    }

    private static boolean fromThisTest(RecordedEvent event) {
        if (event.getStackTrace() == null) {
            return false;
        }
        for (RecordedFrame frame : event.getStackTrace().getFrames()) {
            if (frame.getMethod().getType().getName().startsWith(PinningTest.class.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The same thing once, unrecorded, on another lock. The first time, the JDK loads and initializes
     * classes it needs for this (and that can pin for a moment), so we only look at the second time.
     */
    private static void warmUp() throws InterruptedException {
        Object lock = new Object();
        CountDownLatch gate = new CountDownLatch(1);
        Runnable blockInsideSynchronized = () -> {
            synchronized (lock) {
                block(gate);
            }
        };
        Thread holder = Thread.ofVirtual().start(blockInsideSynchronized);
        Thread waiter = Thread.ofVirtual().start(blockInsideSynchronized);
        waitUntilBlocked(holder, waiter);
        gate.countDown();
        join(holder, waiter);
    }

    private static void waitUntilBlocked(Thread... threads) {
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(5)).until(() -> {
            for (Thread thread : threads) {
                Thread.State state = thread.getState();
                if (state != Thread.State.WAITING && state != Thread.State.BLOCKED && state != Thread.State.TIMED_WAITING) {
                    return false;
                }
            }
            return true;
        });
    }

    private static void join(Thread... threads) throws InterruptedException {
        for (Thread thread : threads) {
            thread.join(Duration.ofSeconds(10));
        }
    }

    static void block(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
