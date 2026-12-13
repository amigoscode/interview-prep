package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaretries.fulfilment.FulfilmentListener;
import com.amigoscode.kafkaretries.fulfilment.WarehouseTimeoutException;
import com.amigoscode.kafkaretries.order.OrderTopics;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.support.KafkaHeaders;

/**
 * Bounded retries and a dead letter topic. The warehouse times out for ever for one order: the
 * fulfilment listener on the orders topic keeps failing on that event.
 */
@Tag("task3")
class DeadLetterTopicIT extends IntegrationTest {

    private static final int PARTITION = 0;

    @Test
    @DisplayName("DLT: orders-dlt exists, with as many partitions as orders")
    void deadLetterTopicExists() {
        assertThat(topicExists(OrderTopics.DEAD_LETTERS)).as(OrderTopics.DEAD_LETTERS + " exists").isTrue();
        assertThat(partitionsOf(OrderTopics.DEAD_LETTERS)).as("partitions of " + OrderTopics.DEAD_LETTERS)
                .isEqualTo(partitionsOf(OrderTopics.ORDERS));
    }

    @Test
    @DisplayName("DLT: an event that keeps failing is tried 3 times, then published to orders-dlt, and the event behind it is fulfilled")
    void triedThreeTimesThenDeadLettered() {
        List<String> ids = newOrderIds("t3a", 2);
        warehouse.timeOut(ids.get(0), 1_000);
        sendPlaced(PARTITION, ids.get(0));
        sendPlaced(PARTITION, ids.get(1));

        awaitFulfilled(List.of(ids.get(1)), 1);

        assertThat(fulfilment.attemptsFor(ids.get(0))).as("attempts at " + ids.get(0)).isEqualTo(3);
        assertThat(readTopic(OrderTopics.DEAD_LETTERS, List.of(ids.get(0)))).as("dead letters of " + ids.get(0)).hasSize(1);
    }

    @Test
    @DisplayName("DLT: the dead letter has the original key, value and partition")
    void deadLetterKeepsTheRecord() {
        List<String> ids = newOrderIds("t3b", 1);
        warehouse.timeOut(ids.getFirst(), 1_000);
        sendPlaced(PARTITION, ids.getFirst());

        ConsumerRecord<String, byte[]> dead = awaitInTopic(OrderTopics.DEAD_LETTERS, ids, 1).getFirst();

        assertThat(dead.key()).as("key").isEqualTo(ids.getFirst());
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).as("value").isEqualTo(ids.getFirst() + ";PLACED;SKU-7;1");
        assertThat(dead.partition()).as("partition in " + OrderTopics.DEAD_LETTERS).isEqualTo(PARTITION);
    }

    @Test
    @DisplayName("DLT: its headers name the exception, the original topic, partition and offset, and the consumer group")
    void deadLetterHeaders() {
        List<String> ids = newOrderIds("t3c", 1);
        warehouse.timeOut(ids.getFirst(), 1_000);
        long offset = sendPlaced(PARTITION, ids.getFirst()).offset();

        ConsumerRecord<String, byte[]> dead = awaitInTopic(OrderTopics.DEAD_LETTERS, ids, 1).getFirst();

        assertThat(header(dead, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)).as(KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)
                .isEqualTo(WarehouseTimeoutException.class.getName());
        assertThat(header(dead, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).as(KafkaHeaders.DLT_EXCEPTION_MESSAGE)
                .contains("warehouse did not answer");
        assertThat(header(dead, KafkaHeaders.DLT_ORIGINAL_TOPIC)).as(KafkaHeaders.DLT_ORIGINAL_TOPIC).isEqualTo(OrderTopics.ORDERS);
        // Partition and offset are binary: a 4-byte int and an 8-byte long, not text.
        assertThat(ByteBuffer.wrap(dead.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION).value()).getInt())
                .as(KafkaHeaders.DLT_ORIGINAL_PARTITION).isEqualTo(PARTITION);
        assertThat(ByteBuffer.wrap(dead.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET).value()).getLong())
                .as(KafkaHeaders.DLT_ORIGINAL_OFFSET).isEqualTo(offset);
        assertThat(header(dead, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).as(KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)
                .isEqualTo(FulfilmentListener.GROUP);
    }

    @Test
    @DisplayName("DLT: a malformed record lands in the dead letter topic with its original bytes")
    void malformedRecordDeadLettered() {
        String topic = newTopicWithDeadLetters("t3-malformed");
        List<String> ids = newOrderIds("t3d", 1);
        send(topic, 0, ids.getFirst(), malformed(ids.getFirst()));

        startFulfilment(topic);

        ConsumerRecord<String, byte[]> dead = awaitInTopic(topic + "-dlt", ids, 1).getFirst();
        assertThat(dead.value()).as("value in " + topic + "-dlt: the original bytes").isEqualTo(malformed(ids.getFirst()));
        assertThat(fulfilment.attemptsFor(ids.getFirst())).as("times the listener was called (it never sees the record)").isZero();
    }
}
