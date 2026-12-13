package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.outbox.demo.TopicReader.Seen;
import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.fault.SimulatedCrash;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.outbox.OutboxRelay;
import com.amigoscode.outbox.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task5")
class AtLeastOnceIT extends IntegrationTest {

    /** Three orders in the outbox. The relay publishes them, crashes before marking them, and runs again. */
    private List<String> crashAfterPublishing(String prefix) {
        List<String> ids = newOrderIds(prefix, 3);
        tx.executeWithoutResult(status -> ids.forEach(id -> outbox.add(OrderEvent.placed(id))));
        OutboxRelay relay = relays.create("relay-" + prefix);
        crashes.arm(CrashSwitch.Point.AFTER_PUBLISH_BEFORE_MARK, 1);

        assertThatThrownBy(relay::publishBatch).isInstanceOf(SimulatedCrash.class);
        assertThat(unsentRows(ids)).as("rows still unsent after the crash").isEqualTo(3);
        assertThat(drain(relay)).as("rows the relay published after it came back").isEqualTo(3);
        return ids;
    }

    @Test
    @DisplayName("At least once: the relay crashes after publishing and before marking, so the next run publishes the same 3 rows again")
    void crashRepublishes() {
        List<String> ids = crashAfterPublishing("t5a");

        assertThat(onTopic(ids)).as("records of the 3 orders on the topic").hasSize(6);
    }

    @Test
    @DisplayName("At least once: both copies of a republished row carry the same event-id header, the event id of the outbox row")
    void republishedRowKeepsItsEventId() {
        List<String> ids = crashAfterPublishing("t5b");

        Map<String, List<String>> eventIdsByOrder = onTopic(ids).stream()
                .collect(Collectors.groupingBy(Seen::key, Collectors.mapping(Seen::eventId, Collectors.toList())));
        for (String id : ids) {
            String inOutbox = jdbc.queryForObject("select event_id::text from outbox where aggregate_id = ?", String.class, id);
            assertThat(eventIdsByOrder.get(id)).as("event-id headers of the 2 records of " + id).containsExactly(inOutbox, inOutbox);
        }
    }

    @Test
    @DisplayName("Idempotent consumer: billing receives the same OrderPlaced twice, with one event id, and creates one invoice")
    void billingSkipsADuplicate() throws Exception {
        String id = newOrderIds("t5c", 1).getFirst();
        String eventId = UUID.randomUUID().toString();

        kafka.send(OrderEvent.placed(id).toRecord(eventId)).get();
        kafka.send(OrderEvent.placed(id).toRecord(eventId)).get();
        awaitBillingHandled(id, 2);

        assertThat(invoices(id)).as("invoices for " + id).isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotent consumer: after the relay crash billing has one invoice per order, and has counted one skipped duplicate for each")
    void endToEndOneInvoicePerOrder() {
        List<String> ids = crashAfterPublishing("t5d");

        for (String id : ids) {
            awaitBillingHandled(id, 2);
            assertThat(invoices(id)).as("invoices for " + id).isEqualTo(1);
            List<Integer> duplicates = jdbc.queryForList("select duplicates from processed_event where order_id = ?", Integer.class, id);
            assertThat(duplicates).as("duplicates billing skipped for " + id).containsExactly(1);
        }
    }
}
