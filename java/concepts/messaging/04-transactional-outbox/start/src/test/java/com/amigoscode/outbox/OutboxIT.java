package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.amigoscode.outbox.demo.TopicReader.Seen;
import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.outbox.OutboxRelay;
import com.amigoscode.outbox.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.IllegalTransactionStateException;

@Tag("task3")
class OutboxIT extends IntegrationTest {

    @Test
    @DisplayName("Outbox: placeOrder saves the order and one unsent OrderPlaced row in the outbox, with an event id and the order id")
    void placeOrderWritesTheOutbox() {
        List<String> id = newOrderIds("t3a", 1);

        orderService.placeOrder(order(id.getFirst()));

        assertThat(ordersSaved(id)).as("orders saved").isEqualTo(1);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select event_id, type, payload, sent_at from outbox where aggregate_id = ?", id.getFirst());
        assertThat(rows).as("outbox rows of " + id.getFirst()).hasSize(1);
        assertThat(rows.getFirst().get("type")).as("type").isEqualTo("OrderPlaced");
        assertThat(rows.getFirst().get("payload")).as("payload").isEqualTo(id.getFirst() + ":OrderPlaced");
        assertThat(rows.getFirst().get("event_id")).as("event id").isNotNull();
        assertThat(rows.getFirst().get("sent_at")).as("sent_at (null until the relay has published it)").isNull();
    }

    @Test
    @DisplayName("Outbox: cancelOrder writes OrderCancelled to the outbox, after the OrderPlaced of the same order")
    void cancelOrderWritesTheOutbox() {
        List<String> id = newOrderIds("t3b", 1);

        orderService.placeOrder(order(id.getFirst()));
        orderService.cancelOrder(id.getFirst());

        assertThat(jdbc.queryForList("select type from outbox where aggregate_id = ? order by id", String.class, id.getFirst()))
                .as("outbox rows of " + id.getFirst() + ", in id order").containsExactly("OrderPlaced", "OrderCancelled");
        assertThat(jdbc.queryForObject("select status from orders where id = ?", String.class, id.getFirst())).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Outbox: the stock check fails, the order rolls back together with its outbox row, and nothing ever reaches the topic")
    void rollbackTakesTheEventWithIt() {
        List<String> id = newOrderIds("t3c", 1);
        stockIs(0);

        assertThatThrownBy(() -> orderService.placeOrder(order(id.getFirst()))).isInstanceOf(DataIntegrityViolationException.class);
        kafka.flush();
        drain(relays.create("relay-t3c"));

        assertThat(ordersSaved(id)).as("orders saved").isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox where aggregate_id = ?", Integer.class, id.getFirst()))
                .as("outbox rows of " + id.getFirst()).isZero();
        assertThat(onTopic(id)).as("records of " + id.getFirst() + " on the topic").isEmpty();
    }

    @Test
    @DisplayName("Outbox: while Kafka refuses records the orders wait in the outbox; once it is back, 10 orders saved and 10 events published")
    void nothingIsLostDuringAnOutage() {
        List<String> ids = newOrderIds("t3d", 10);
        OutboxRelay relay = relays.create("relay-t3d");

        outage.start();
        ids.forEach(id -> orderService.placeOrder(order(id)));
        kafka.flush();
        Throwable failed = catchThrowable(relay::publishBatch);
        int waiting = unsentRows(ids);
        outage.end();
        drain(relay);

        assertThat(ordersSaved(ids)).as("orders saved").isEqualTo(10);
        assertThat(waiting).as("rows waiting in the outbox during the outage").isEqualTo(10);
        assertThat(failed).as("what the relay got while Kafka refused records").isNotNull();
        assertThat(onTopic(ids)).as("OrderPlaced events on the topic once Kafka is back")
                .extracting(seen -> seen.event().orderId()).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(unsentRows(ids)).as("rows still unsent").isZero();
    }

    @Test
    @DisplayName("Relay: publishes the rows in outbox order with the order id as key, then marks them as sent")
    void relayPublishesInOrderAndMarks() {
        List<String> id = newOrderIds("t3e", 1);
        tx.executeWithoutResult(status -> {
            outbox.add(OrderEvent.placed(id.getFirst()));
            outbox.add(OrderEvent.cancelled(id.getFirst()));
        });

        int published = drain(relays.create("relay-t3e"));

        List<Seen> seen = onTopic(id);
        assertThat(published).as("rows published").isEqualTo(2);
        assertThat(seen).extracting(s -> s.event().type()).as("events on the topic, in offset order")
                .containsExactly(EventType.PLACED, EventType.CANCELLED);
        assertThat(seen).extracting(Seen::key).as("keys").containsOnly(id.getFirst());
        assertThat(jdbc.queryForList("select sent_by from outbox where aggregate_id = ?", String.class, id.getFirst()))
                .as("sent_by of the rows").containsOnly("relay-t3e");
    }

    @Test
    @DisplayName("Outbox: add refuses to run without a transaction, because a row written on its own is just another dual write")
    void outboxNeedsATransaction() {
        assertThatThrownBy(() -> outbox.add(OrderEvent.placed(newOrderIds("t3f", 1).getFirst())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
