package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.lag.ConsumerLag.PartitionLag;
import com.amigoscode.kafkaordering.notification.NotificationListener;
import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderTopic;
import com.amigoscode.kafkaordering.shipping.ShippingListener;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Lag, read from the broker with the AdminClient exactly as ./inspect does. Every test writes 5
 * events straight to partition 0 while the shipping consumer of partition 0 is held.
 */
@Tag("task6")
class ConsumerLagIT extends IntegrationTest {

    private static final int PARTITION = 0;
    private static final int WAITING = 5;

    @BeforeEach
    void everyGroupHasCaughtUp() {
        // One event first, so both groups have a committed offset on partition 0, then wait until
        // both have processed everything that is already there.
        send(newOrderIds("t6-warm-up", 1).getFirst(), EventType.CREATED);
        await().atMost(Duration.ofSeconds(30)).until(() -> caughtUp(ShippingListener.GROUP) && caughtUp(NotificationListener.GROUP));
    }

    @Test
    @DisplayName("Lag: while the shipping consumer of a partition is held, its lag equals the 5 events waiting for it")
    void lagGrowsWhileTheConsumerIsHeld() {
        PartitionLag lag = holdShippingAndSend();

        assertThat(lag.lag()).as("lag of group " + ShippingListener.GROUP + " on partition " + PARTITION
                + " (committed " + lag.committed() + ", end " + lag.end() + ")").isEqualTo(WAITING);
    }

    @Test
    @DisplayName("Lag: lag belongs to a group, so notifications processes the same 5 events and its lag drops to 0")
    void lagIsPerGroup() {
        holdShippingAndSend();

        await().atMost(Duration.ofSeconds(30)).until(() -> lag(NotificationListener.GROUP, PARTITION).lag() == 0);
        assertThat(lag(ShippingListener.GROUP, PARTITION).lag()).as("lag of group " + ShippingListener.GROUP
                + ", still held").isEqualTo(WAITING);
    }

    @Test
    @DisplayName("Lag: once the consumer catches up, the committed offset reaches the end offset and the lag is 0")
    void lagReturnsToZero() {
        holdShippingAndSend();

        warehouse.release();

        await().atMost(Duration.ofSeconds(30)).until(() -> lag(ShippingListener.GROUP, PARTITION).lag() == 0);
        PartitionLag lag = lag(ShippingListener.GROUP, PARTITION);
        assertThat(lag.committed()).as("committed offset").isEqualTo(lag.end());
    }

    /** Holds the shipping consumer of partition 0, sends 5 events there, and returns the lag once it is stuck. */
    private PartitionLag holdShippingAndSend() {
        warehouse.holdPartition(PARTITION);
        int arrivalsBefore = warehouse.arrivals(PARTITION);
        List<String> orderIds = newOrderIds("t6", WAITING);
        orderIds.forEach(orderId -> send(orderId, EventType.CREATED));
        await().atMost(Duration.ofSeconds(30)).until(() -> warehouse.arrivals(PARTITION) > arrivalsBefore);
        return lag(ShippingListener.GROUP, PARTITION);
    }

    private void send(String orderId, EventType type) {
        placement(kafka.send(OrderTopic.NAME, PARTITION, orderId, new OrderEvent(orderId, type).toValue()));
    }

    private boolean caughtUp(String group) {
        PartitionLag lag = lag(group, PARTITION);
        return lag.committed() != null && lag.lag() == 0;
    }
}
