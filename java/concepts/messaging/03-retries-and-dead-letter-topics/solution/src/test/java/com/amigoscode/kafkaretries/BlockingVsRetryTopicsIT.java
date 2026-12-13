package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaretries.email.EmailListener;
import com.amigoscode.kafkaretries.email.SimulatedEmailGateway.Sent;
import com.amigoscode.kafkaretries.fulfilment.FulfilmentLog.Done;
import com.amigoscode.kafkaretries.lag.ConsumerLag;
import com.amigoscode.kafkaretries.order.EventType;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Blocking retries (fulfilment: the record is retried where it is) against non-blocking retries
 * (emails: the record moves to a retry topic). Every test sends PLACED and then CANCELLED for one
 * order, and the first try of PLACED fails.
 */
@Tag("task5")
class BlockingVsRetryTopicsIT extends IntegrationTest {

    private static final int PARTITION = 1;
    /** The container @RetryableTopic creates for the retry topic: listener id + retry suffix. */
    private static final String RETRY_CONTAINER = EmailListener.ID + "-emails-retry";
    /** The consumer group of the container that reads the email dead letter topic. */
    private static final String DLT_GROUP = EmailListener.ID + "-emails-dlt";

    @Autowired
    private EmailListener emailListener;

    @AfterEach
    void resumeRetries() {
        MessageListenerContainer retries = registry.getListenerContainer(RETRY_CONTAINER);
        if (retries != null) {
            retries.resume();
        }
    }

    @Test
    @DisplayName("Blocking: fulfilment retries PLACED where it is, and CANCELLED of the same order waits until PLACED succeeds")
    void blockingKeepsOrder() {
        List<String> ids = newOrderIds("t5a", 1);
        String id = ids.getFirst();
        warehouse.timeOut(id, 2);
        send(PARTITION, id, OrderEvent.placed(id, "SKU-7", 1));
        send(PARTITION, id, OrderEvent.cancelled(id));

        awaitFulfilled(ids, 2);

        assertThat(fulfilment.doneFor(ids)).extracting(Done::type).as("fulfilled, in this order").containsExactly("PLACED", "CANCELLED");
        assertThat(fulfilment.doneFor(ids).getFirst().attempt()).as("attempt on which PLACED went through").isEqualTo(3);
    }

    @Test
    @DisplayName("Retry topics: a failed email moves to orders-emails-retry and the emails group moves on: its lag on orders is 0 while the email waits")
    void failedEmailMovesToRetryTopic() {
        String id = holdRetriesAndFailFirstPlacedEmail("t5b");

        await("the PLACED email in " + EmailListener.RETRY_TOPIC).atMost(Duration.ofSeconds(20)).until(() -> !readTopic(EmailListener.RETRY_TOPIC, List.of(id)).isEmpty());
        await("lag of group emails on partition " + PARTITION + " is 0").atMost(Duration.ofSeconds(20)).until(() -> lag(EmailListener.GROUP, OrderTopics.ORDERS, PARTITION).lag() == 0);
        assertThat(emails.sentFor(List.of(id))).extracting(Sent::type).as("emails sent so far").containsExactly(EventType.CANCELLED);
    }

    @Test
    @DisplayName("Retry topics: the next email of the same order overtakes it: CANCELLED is sent before PLACED")
    void nextEmailOvertakes() {
        String id = holdRetriesAndFailFirstPlacedEmail("t5c");
        await("the first email of " + id + " sent").atMost(Duration.ofSeconds(20)).until(() -> !emails.sentFor(List.of(id)).isEmpty());

        registry.getListenerContainer(RETRY_CONTAINER).resume();

        await("both emails of " + id + " sent").atMost(Duration.ofSeconds(20)).until(() -> emails.sentFor(List.of(id)).size() == 2);
        assertThat(emails.sentFor(List.of(id))).extracting(Sent::type).as("emails, in the order they went out")
                .containsExactly(EventType.CANCELLED, EventType.PLACED);
        assertThat(emails.attempts(id, EventType.PLACED)).as("attempts at the PLACED email").isEqualTo(2);
    }

    @Test
    @DisplayName("Retry topics: an email that keeps failing ends in orders-emails-dlt after 3 attempts")
    void emailEndsInItsDeadLetterTopic() {
        List<String> ids = newOrderIds("t5d", 1);
        String id = ids.getFirst();
        emails.timeOut(id, EventType.PLACED, 1_000);
        send(PARTITION, id, OrderEvent.placed(id, "SKU-7", 1));

        awaitInTopic(EmailListener.DEAD_LETTERS, ids, 1);

        assertThat(emails.attempts(id, EventType.PLACED)).as("attempts at the PLACED email").isEqualTo(3);
    }

    @Test
    @DisplayName("Retry topics: EmailListener's @DltHandler handles the dead email once, and orders-emails-dlt holds it once")
    void deadEmailHandledOnce() {
        List<String> ids = newOrderIds("t5e", 1);
        String id = ids.getFirst();
        emails.timeOut(id, EventType.PLACED, 1_000);
        send(PARTITION, id, OrderEvent.placed(id, "SKU-7", 1));

        await("EmailListener.onDeadLetter called for " + id).atMost(Duration.ofSeconds(20))
                .until(() -> emailListener.deadLettered().contains(id));
        await("the DLT handler's group has finished " + EmailListener.DEAD_LETTERS).atMost(Duration.ofSeconds(20))
                .until(() -> ConsumerLag.total(ConsumerLag.of(admin, DLT_GROUP, EmailListener.DEAD_LETTERS)) == 0);
        assertThat(readTopic(EmailListener.DEAD_LETTERS, ids)).as("records for " + id + " in " + EmailListener.DEAD_LETTERS).hasSize(1);
        assertThat(emailListener.deadLettered()).as("times the DLT handler saw " + id).containsOnlyOnce(id);
    }

    /**
     * Pauses the retry topic's consumer, so a retried email cannot go out until the test says so,
     * then sends PLACED (whose first email fails) and CANCELLED. Returns the order id.
     */
    private String holdRetriesAndFailFirstPlacedEmail(String prefix) {
        MessageListenerContainer retries = registry.getListenerContainer(RETRY_CONTAINER);
        assertThat(retries).as("listener container " + RETRY_CONTAINER + " (created by @RetryableTopic on EmailListener)").isNotNull();
        retries.pause();
        await().atMost(Duration.ofSeconds(20)).until(retries::isContainerPaused);
        String id = newOrderIds(prefix, 1).getFirst();
        emails.timeOut(id, EventType.PLACED, 1);
        send(PARTITION, id, OrderEvent.placed(id, "SKU-7", 1));
        send(PARTITION, id, OrderEvent.cancelled(id));
        return id;
    }
}
