package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.Outcome;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.sqs.QueueType;
import com.amigoscode.sqsdlq.sqs.Queues;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import com.amigoscode.sqsdlq.worker.EventWorker;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Task 1. These pass from the start. They use a queue with no redrive policy, made straight through
 * the SDK, and show what a message that always fails does to it.
 */
@Tag("task1")
class PoisonMessageIT extends IntegrationTest {

    @Test
    @DisplayName("SQS: a message that is received and not deleted comes back after the visibility timeout, its ApproximateReceiveCount 1, 2, 3")
    void theReceiveCountClimbs() {
        String url = plainQueue();
        sqs.sendMessage(b -> b.queueUrl(url).messageBody("anything"));

        for (int expected = 1; expected <= 3; expected++) {
            Message message = receiveWhenVisible(url);
            assertThat(receiveCount(message)).as("receive count on receive " + expected).isEqualTo(expected);
        }
        assertThat(stats(url).notVisible()).as("still in the queue, in flight").isEqualTo(1);
    }

    @Test
    @DisplayName("No redrive policy: a malformed message fails on every receive and is never deleted (5 receives and counting), while the 19 good events are applied")
    void aPoisonMessageStaysForEver() {
        String url = plainQueue();
        EventQueue queue = new EventQueue(Queues.nameOf(url), url, arnOf(url), null, null, null, QueueType.STANDARD, VISIBILITY_TIMEOUT);
        for (int n = 1; n <= 20; n++) {
            if (n == 2) {
                publishMalformed(queue, eventId(n), account(2));
            } else {
                publish(queue, AccountEvent.deposit(eventId(n), account((n - 1) % 5 + 1), 100));
            }
        }
        EventWorker worker = worker("worker-1", queue);

        run(worker);
        awaitUntil(() -> attempts("EVT-0002") >= 5 && applied() == 19);

        assertThat(attempts("EVT-0002", Outcome.FAILED)).as("failed attempts at EVT-0002").isGreaterThanOrEqualTo(5);
        assertThat(applied()).as("good events applied").isEqualTo(19);
        assertThat(jdbc.queryForObject("select count(*) from event_attempt where outcome = 'FAILED' and label <> 'EVT-0002'",
                Integer.class)).as("failed attempts at any other event").isZero();
        assertThat(stats(url).total()).as("messages left in the queue").isEqualTo(1);
    }

    /** A queue with no dead-letter queue and no redrive policy, created straight through the SDK. */
    private String plainQueue() {
        return createQueueDirectly("plain-" + UUID.randomUUID(),
                Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(VISIBILITY_TIMEOUT)));
    }

    /** Receives until the message is there, which happens once its visibility timeout has run out. */
    private Message receiveWhenVisible(String url) {
        AtomicReference<Message> received = new AtomicReference<>();
        awaitUntil(() -> {
            List<Message> messages = receiveDirectly(url, 1, 1);
            if (messages.isEmpty()) {
                return false;
            }
            received.set(messages.getFirst());
            return true;
        });
        return received.get();
    }
}
