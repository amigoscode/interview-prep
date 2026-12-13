package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.outbox.OutboxMessage;
import com.amigoscode.outbox.outbox.OutboxRelay;
import com.amigoscode.outbox.outbox.RelayHooks;
import com.amigoscode.outbox.support.IntegrationTest;
import com.amigoscode.outbox.support.RecordingHooks;
import com.amigoscode.outbox.support.RelayGate;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task6")
class SeveralRelaysIT extends IntegrationTest {

    /**
     * 20 orders in the outbox. Relay A reads its batch of 10 and is held there. Relay B polls while
     * A holds it, then A goes on, and both drain the outbox. Returns A's first batch and B's rows.
     */
    private record Race(List<String> ids, List<OutboxMessage> heldByA, List<OutboxMessage> readByB) {
    }

    private Race race(String prefix) throws Exception {
        List<String> ids = newOrderIds(prefix, 20);
        tx.executeWithoutResult(status -> ids.forEach(id -> outbox.add(OrderEvent.placed(id))));
        RelayGate gate = new RelayGate();
        RecordingHooks recordB = new RecordingHooks();
        OutboxRelay a = relays.create("relay-a", 10, gate);
        OutboxRelay b = relays.create("relay-b", 10, recordB);

        CompletableFuture<Integer> aFirstBatch = CompletableFuture.supplyAsync(a::publishBatch);
        gate.awaitClaimed();
        List<OutboxMessage> firstBatchOfB = List.copyOf(recordB.rows());
        b.publishBatch();
        List<OutboxMessage> readByB = recordB.rows().subList(firstBatchOfB.size(), recordB.rows().size());
        gate.release();
        aFirstBatch.join();
        drain(a);
        drain(b);
        return new Race(ids, gate.batch(), List.copyOf(readByB));
    }

    @Test
    @DisplayName("Several relays: while relay A holds its batch, relay B takes the next rows, not the same ones")
    void secondRelaySkipsLockedRows() throws Exception {
        Race race = race("t6a");

        List<Long> heldByA = race.heldByA().stream().map(OutboxMessage::id).toList();
        assertThat(heldByA).as("rows relay A holds").hasSize(10);
        assertThat(race.readByB()).extracting(OutboxMessage::id).as("rows relay B read while A held its batch")
                .hasSize(10).doesNotContainAnyElementsOf(heldByA);
    }

    @Test
    @DisplayName("Several relays: two relays drain the same outbox at the same time and every row reaches the topic exactly once")
    void everyRowOnce() throws Exception {
        Race race = race("t6b");

        assertThat(onTopic(race.ids())).extracting(seen -> seen.event().orderId()).as("OrderPlaced records of the 20 orders")
                .containsExactlyInAnyOrderElementsOf(race.ids());
    }

    @Test
    @DisplayName("Several relays: while relay A holds an order's OrderPlaced, relay B does not publish its OrderCancelled ahead of it")
    void laterEventNeverOvertakes() throws Exception {
        List<String> ids = newOrderIds("t6c", 2);
        String x = ids.get(0);
        String y = ids.get(1);
        tx.executeWithoutResult(status -> {
            outbox.add(OrderEvent.placed(x));
            outbox.add(OrderEvent.placed(y));
            outbox.add(OrderEvent.cancelled(x));
        });
        RelayGate gate = new RelayGate();
        OutboxRelay a = relays.create("relay-a", 2, gate);
        OutboxRelay b = relays.create("relay-b", 10, RelayHooks.NONE);

        CompletableFuture<Integer> aFirstBatch = CompletableFuture.supplyAsync(a::publishBatch);
        gate.awaitClaimed();
        b.publishBatch();
        gate.release();
        aFirstBatch.join();
        drain(a);
        drain(b);

        assertThat(onTopic(List.of(x))).extracting(seen -> seen.event().type()).as("events of " + x + " on the topic, in offset order")
                .containsExactly(EventType.PLACED, EventType.CANCELLED);
    }

    @Test
    @DisplayName("Cleanup: rows sent more than an hour ago are deleted, rows sent a moment ago are kept")
    void cleanupDeletesOldSentRows() {
        List<String> ids = newOrderIds("t6d", 2);
        tx.executeWithoutResult(status -> ids.forEach(id -> outbox.add(OrderEvent.placed(id))));
        drain(relays.create("relay-t6d"));
        jdbc.update("update outbox set created_at = now() - interval '2 hours', sent_at = now() - interval '2 hours' where aggregate_id = ?",
                ids.get(0));

        cleanup.deleteSentOlderThan(Duration.ofHours(1));

        assertThat(jdbc.queryForList("select aggregate_id from outbox where aggregate_id = any(?)", String.class,
                (Object) ids.toArray(String[]::new))).as("rows left").containsExactly(ids.get(1));
    }

    @Test
    @DisplayName("Cleanup: a row that has not been sent is never deleted, however old it is")
    void cleanupKeepsUnsentRows() {
        List<String> id = newOrderIds("t6e", 1);
        tx.executeWithoutResult(status -> outbox.add(OrderEvent.placed(id.getFirst())));
        jdbc.update("update outbox set created_at = now() - interval '2 hours' where aggregate_id = ?", id.getFirst());

        cleanup.deleteSentOlderThan(Duration.ofHours(1));

        assertThat(unsentRows(id)).as("unsent rows of " + id.getFirst() + " after the cleanup").isEqualTo(1);
    }
}
