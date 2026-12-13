package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaretries.dlt.DeadLetterReplayer;
import com.amigoscode.kafkaretries.lag.ConsumerLag;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderTopics;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.support.KafkaHeaders;

/**
 * Replaying dead letters once the bug is fixed. Every test has a dead letter topic of its own
 * holding 3 dead letters, as the error handler would have written them, and replays it into orders.
 */
@Tag("task6")
class DeadLetterReplayIT extends IntegrationTest {

    private static final int DEAD = 3;

    @Autowired
    private DeadLetterReplayer replayer;

    @Test
    @DisplayName("Replay: every dead letter goes back to orders with its key and value, and fulfilment processes it")
    void replayedAndProcessed() {
        List<String> ids = newOrderIds("t6a", DEAD);
        String deadLetters = deadLettersFor(ids);

        int replayed = replayer.replay(deadLetters, OrderTopics.ORDERS);

        assertThat(replayed).as("records replayed").isEqualTo(DEAD);
        awaitFulfilled(ids, DEAD);
        assertThat(readTopic(OrderTopics.ORDERS, ids)).as("records in orders")
                .allSatisfy(r -> assertThat(new String(r.value(), StandardCharsets.UTF_8)).startsWith(r.key() + ";PLACED"));
    }

    @Test
    @DisplayName("Replay: a second replay sends nothing: the replayer remembers how far it got (group dlt-replay)")
    void secondReplaySendsNothing() {
        List<String> ids = newOrderIds("t6b", DEAD);
        String deadLetters = deadLettersFor(ids);

        replayer.replay(deadLetters, OrderTopics.ORDERS);
        int second = replayer.replay(deadLetters, OrderTopics.ORDERS);

        assertThat(second).as("records replayed by the second run").isZero();
        awaitFulfilled(ids, DEAD);
        assertThat(readTopic(OrderTopics.ORDERS, ids)).as("records in orders after two replays").hasSize(DEAD);
    }

    @Test
    @DisplayName("Replay: afterwards no dead letter is waiting: the lag of group dlt-replay on the dead letter topic is 0")
    void nothingLeftWaiting() {
        List<String> ids = newOrderIds("t6c", DEAD);
        String deadLetters = deadLettersFor(ids);

        replayer.replay(deadLetters, OrderTopics.ORDERS);

        long waiting = ConsumerLag.total(ConsumerLag.of(admin, DeadLetterReplayer.GROUP, deadLetters));
        assertThat(waiting).as("lag of " + DeadLetterReplayer.GROUP + " on " + deadLetters).isZero();
    }

    /** A dead letter topic of its own with one dead letter per order, headers and all. */
    private String deadLettersFor(List<String> ids) {
        String topic = newTopic("t6-dlt", 1);
        for (String id : ids) {
            ProducerRecord<String, Object> record = new ProducerRecord<>(topic, 0, id, OrderEvent.placed(id, "SKU-7", 1));
            record.headers().add(KafkaHeaders.DLT_ORIGINAL_TOPIC, OrderTopics.ORDERS.getBytes(StandardCharsets.UTF_8));
            record.headers().add(KafkaHeaders.DLT_EXCEPTION_MESSAGE, "warehouse did not answer".getBytes(StandardCharsets.UTF_8));
            placement(kafka.send(record));
        }
        return topic;
    }
}
