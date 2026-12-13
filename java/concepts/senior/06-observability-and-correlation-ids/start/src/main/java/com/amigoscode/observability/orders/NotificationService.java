package com.amigoscode.observability.orders;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Sends the confirmation email after the order is answered. @Async: Spring runs it on the
 * application task executor (threads named email-1, email-2, ...), not on the request thread.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final ObservationRegistry observations;
    private final AtomicInteger sent = new AtomicInteger();

    public NotificationService(ObservationRegistry observations) {
        this.observations = observations;
    }

    @Async
    public void sendConfirmation(long orderId, String userId) {
        try {
            // An observation is a timer and, when tracing is on, a span: "order.confirmation-email".
            Observation.createNotStarted("order.confirmation-email", observations)
                    .lowCardinalityKeyValue("channel", "email")
                    .observe(() -> {
                        log.info("Sending confirmation email for order {} to {}", orderId, userId);
                        log.info("Confirmation email for order {} sent", orderId);
                    });
        } finally {
            sent.incrementAndGet();
        }
    }

    /** How many confirmation emails have been sent since the application started. */
    public int sent() {
        return sent.get();
    }
}
