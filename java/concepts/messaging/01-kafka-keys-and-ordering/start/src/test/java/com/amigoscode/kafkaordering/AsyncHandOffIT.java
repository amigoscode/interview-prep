package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderTopic;
import com.amigoscode.kafkaordering.support.ControllableEmailGateway.Sent;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The events are sent with a key here (straight through KafkaTemplate, not through your
 * publisher), so all of them are on one partition. Anything that reorders them happens in the
 * consumer.
 */
@Tag("task5")
class AsyncHandOffIT extends IntegrationTest {

    @Test
    @DisplayName("Async: each email is sent on the Kafka consumer thread that received the event, not handed to another thread")
    void emailsAreSentOnTheConsumerThread() {
        String orderId = newOrderIds("t5a", 1).getFirst();

        sendWithKey(orderId);
        await().atMost(Duration.ofSeconds(30)).until(() -> emails.sentFor(orderId).size() >= 3);

        // Spring Kafka names its consumer threads <listener id>-<n>-C-<n>, here notifications-0-C-1.
        assertThat(emails.sentFor(orderId)).extracting(Sent::thread).as("threads that sent the emails")
                .allMatch(thread -> thread.startsWith("notifications-") && thread.contains("-C-"));
    }

    @Test
    @DisplayName("Async: a slow PAID email does not let the SHIPPED email overtake it")
    void slowEmailIsNotOvertaken() {
        String orderId = newOrderIds("t5b", 1).getFirst();
        emails.slowDown(EventType.PAID, EventType.SHIPPED);

        sendWithKey(orderId);
        await().atMost(Duration.ofSeconds(30)).until(() -> emails.sentFor(orderId).size() >= 3);

        assertThat(emails.typesSentFor(orderId)).as("emails " + orderId + " got, in the order they were sent")
                .containsExactly(EventType.CREATED, EventType.PAID, EventType.SHIPPED);
    }

    private void sendWithKey(String orderId) {
        for (EventType type : SHIPPED_ORDER) {
            placement(kafka.send(OrderTopic.NAME, orderId, new OrderEvent(orderId, type).toValue()));
        }
    }
}
