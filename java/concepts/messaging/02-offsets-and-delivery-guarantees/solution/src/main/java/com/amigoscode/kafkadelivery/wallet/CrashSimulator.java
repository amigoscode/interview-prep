package com.amigoscode.kafkadelivery.wallet;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Pulls the plug on the wallet service at an exact point, so the demo and the tests can crash it
 * the same way every time instead of hoping for bad luck. Production code would not have this.
 *
 * <p>WalletListener calls {@link #afterCredit} after every payment it has handled. That call
 * remembers the delivery (so redeliveries can be counted), then, if armed:
 * <ul>
 *   <li>{@link #crashAfter}: throws SimulatedCrash. WalletErrorHandling stops the consumer
 *       without committing anything more, exactly as if the process had died here.</li>
 *   <li>{@link #freezeAfter}: blocks the consumer thread until {@link #release}, like a very long
 *       garbage collection pause or a call that hangs. Kafka cannot tell that from a dead consumer.</li>
 * </ul>
 */
@Component
public class CrashSimulator {

    /** One payment handed to the listener: which event, from where, on which consumer thread. */
    public record Delivery(String eventId, String walletId, int partition, long offset, String thread) {
    }

    private final List<Delivery> deliveries = new CopyOnWriteArrayList<>();
    private int countdown;
    private int crashesLeft;
    private int crashEvery;
    private int crashes;
    private int freezeCountdown;
    private volatile CountDownLatch frozen = new CountDownLatch(1);
    private volatile CountDownLatch release = new CountDownLatch(0);
    private volatile String frozenThread;

    /** Disarms everything, lets a frozen thread go and forgets every delivery. */
    public synchronized void reset() {
        crashesLeft = 0;
        countdown = 0;
        freezeCountdown = 0;
        crashes = 0;
        release.countDown();
        frozen = new CountDownLatch(1);
        frozenThread = null;
        deliveries.clear();
    }

    /** Crash after the next {@code payments} payments, then again after as many more, {@code times} times in all. */
    public synchronized void crashAfter(int payments, int times) {
        crashEvery = payments;
        countdown = payments;
        crashesLeft = times;
    }

    public void crashAfter(int payments) {
        crashAfter(payments, 1);
    }

    /** Freeze the thread that handles the {@code payments}-th payment from now, until {@link #release()}. */
    public synchronized void freezeAfter(int payments) {
        freezeCountdown = payments;
        frozen = new CountDownLatch(1);
        release = new CountDownLatch(1);
        frozenThread = null;
    }

    public void release() {
        release.countDown();
    }

    /** Waits until a thread is frozen. */
    public boolean awaitFrozen(long seconds) throws InterruptedException {
        return frozen.await(seconds, TimeUnit.SECONDS);
    }

    public String frozenThread() {
        return frozenThread;
    }

    public synchronized int crashes() {
        return crashes;
    }

    public List<Delivery> deliveries() {
        return List.copyOf(deliveries);
    }

    /** How many times this event has been handed to the listener. */
    public long deliveriesOf(String eventId) {
        return deliveries.stream().filter(d -> d.eventId().equals(eventId)).count();
    }

    /** Called by WalletListener after each payment it has handled. */
    public void afterCredit(PaymentReceived payment, int partition, long offset) {
        deliveries.add(new Delivery(payment.eventId(), payment.walletId(), partition, offset, Thread.currentThread().getName()));
        boolean freeze;
        synchronized (this) {
            if (crashesLeft > 0 && --countdown == 0) {
                crashes++;
                crashesLeft--;
                countdown = crashEvery;
                throw new SimulatedCrash("Simulated crash after offset " + offset + " of partition " + partition);
            }
            freeze = freezeCountdown > 0 && --freezeCountdown == 0;
            if (freeze) {
                frozenThread = Thread.currentThread().getName();
            }
        }
        if (freeze) {
            frozen.countDown();
            try {
                release.await(120, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
