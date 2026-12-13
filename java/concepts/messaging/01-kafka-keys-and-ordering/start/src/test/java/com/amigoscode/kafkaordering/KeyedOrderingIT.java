package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.shipping.OrderTracker.OrderView;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.producer.internals.BuiltInPartitioner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task2")
class KeyedOrderingIT extends IntegrationTest {

    @Test
    @DisplayName("Key: the 3 events of one order are sent with the order id as key and land on the same partition")
    void eventsOfOneOrderShareAPartition() {
        String orderId = newOrderIds("t2a", 1).getFirst();

        List<Placement> placements = publishAll(List.of(orderId), true);

        assertThat(placements).extracting(Placement::key).as("keys").containsOnly(orderId);
        assertThat(placements).extracting(Placement::partition).as("partitions of CREATED, PAID, SHIPPED")
                .containsOnly(placements.getFirst().partition());
    }

    @Test
    @DisplayName("Key: the partition is murmur2(order id) % number of partitions, the same rule as Kafka's default partitioner")
    void partitionComesFromTheKeyHash() {
        int partitions = orderPartitions();

        List<Placement> placements = publishAll(newOrderIds("t2b", 20), true);

        for (Placement placement : placements) {
            int expected = BuiltInPartitioner.partitionForKey(placement.orderId().getBytes(StandardCharsets.UTF_8), partitions);
            assertThat(placement.partition()).as("partition of " + placement.orderId() + " " + placement.type()).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("Key: in that partition, the offsets of one order's events go up in the order they were sent")
    void offsetsFollowTheSendOrder() {
        String orderId = newOrderIds("t2c", 1).getFirst();

        List<Placement> placements = publishAll(List.of(orderId), true);

        assertThat(placements).extracting(Placement::partition).as("one partition").containsOnly(placements.getFirst().partition());
        assertThat(placements).extracting(Placement::offset).as("offsets of CREATED, PAID, SHIPPED").isSorted().doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("Key: 30 orders, one partition held back while the others finish: shipping sees every order in order")
    void everyOrderInOrderEvenWhenOnePartitionIsSlow() {
        List<String> orderIds = newOrderIds("t2d", 30);
        int slowPartition = 0;
        warehouse.holdPartition(slowPartition);

        List<Placement> placements = publishAll(orderIds, true);
        long notOnTheSlowPartition = placements.stream().filter(p -> p.partition() != slowPartition).count();

        // Everything that is not on the slow partition gets handled first.
        await().atMost(Duration.ofSeconds(30)).until(() -> tracker.orders(orderIds).stream()
                .flatMap(order -> order.received().stream()).filter(r -> r.partition() != slowPartition).count() >= notOnTheSlowPartition);
        warehouse.release();
        awaitShippingReceived(orderIds, orderIds.size() * SHIPPED_ORDER.size());

        List<OrderView> outOfOrder = tracker.orders(orderIds).stream().filter(order -> !order.inOrder()).toList();
        assertThat(outOfOrder).as(outOfOrder.size() + " of " + orderIds.size() + " orders saw their events out of order")
                .extracting(o -> o.orderId() + " received " + o.types()).isEmpty();
        assertThat(tracker.orders(orderIds)).extracting(OrderView::types).as("events received per order")
                .containsOnly(List.of(EventType.CREATED, EventType.PAID, EventType.SHIPPED));
    }
}
