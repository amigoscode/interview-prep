package com.amigoscode.outbox.naive;

import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.order.OrderEvent;
import java.util.UUID;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sends the events of AfterCommitOrderService once their transaction has committed. If the
 * transaction rolls back, Spring never calls this method.
 */
@Component
public class AfterCommitSender {

    private final KafkaTemplate<String, String> kafka;
    private final CrashSwitch crashes;

    public AfterCommitSender(KafkaTemplate<String, String> kafka, CrashSwitch crashes) {
        this.kafka = kafka;
        this.crashes = crashes;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void send(OrderEvent event) {
        // The order is committed. The event exists only in the memory of this process.
        crashes.check(CrashSwitch.Point.AFTER_COMMIT_BEFORE_SEND);
        kafka.send(event.toRecord(UUID.randomUUID().toString()));
    }
}
