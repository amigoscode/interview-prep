package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaretries.fulfilment.FulfilmentLog.Done;
import com.amigoscode.kafkaretries.fulfilment.InvalidOrderException;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.KafkaHeaders;

/** Not every error deserves a retry: a broken rule never heals, a timeout usually does. */
@Tag("task4")
class ClassifyingErrorsIT extends IntegrationTest {

    private static final int PARTITION = 1;

    @Test
    @DisplayName("Classify: an invalid order (quantity 0) goes to orders-dlt after 1 attempt, and the event behind it is fulfilled")
    void invalidOrderNotRetried() {
        List<String> ids = newOrderIds("t4a", 2);
        send(PARTITION, ids.get(0), OrderEvent.placed(ids.get(0), "SKU-7", 0));
        sendPlaced(PARTITION, ids.get(1));

        awaitFulfilled(List.of(ids.get(1)), 1);

        assertThat(fulfilment.attemptsFor(ids.get(0))).as("attempts at the invalid order").isEqualTo(1);
        assertThat(readTopic(OrderTopics.DEAD_LETTERS, List.of(ids.get(0)))).as("dead letters of the invalid order").hasSize(1);
    }

    @Test
    @DisplayName("Classify: the dead letter of an invalid order names InvalidOrderException as the cause")
    void invalidOrderDeadLetterSaysWhy() {
        List<String> ids = newOrderIds("t4b", 1);
        send(PARTITION, ids.getFirst(), OrderEvent.placed(ids.getFirst(), "SKU-7", 0));

        ConsumerRecord<String, byte[]> dead = awaitInTopic(OrderTopics.DEAD_LETTERS, ids, 1).getFirst();

        assertThat(header(dead, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)).as(KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)
                .isEqualTo(InvalidOrderException.class.getName());
    }

    @Test
    @DisplayName("Classify: a warehouse timeout that clears after 2 failures is retried, fulfilled on attempt 3, nothing in the DLT")
    void transientTimeoutRetried() {
        List<String> ids = newOrderIds("t4c", 1);
        warehouse.timeOut(ids.getFirst(), 2);
        sendPlaced(PARTITION, ids.getFirst());

        awaitFulfilled(ids, 1);

        Done done = fulfilment.doneFor(ids).getFirst();
        assertThat(done.attempt()).as("attempt on which it went through").isEqualTo(3);
        assertThat(fulfilment.attemptsFor(ids.getFirst())).as("attempts in total").isEqualTo(3);
        assertThat(readTopic(OrderTopics.DEAD_LETTERS, ids)).as("dead letters").isEmpty();
    }
}
