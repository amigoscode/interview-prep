package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** Documents the bug. These pass in start/ and in solution/: DualWriteOrderService stays broken for ever. */
@Tag("task1")
class DualWriteIT extends IntegrationTest {

    @Test
    @DisplayName("Dual write: while Kafka refuses records, placeOrder commits the order and its OrderPlaced event is lost")
    void lostEvent() {
        List<String> id = newOrderIds("t1a", 1);
        outage.start();

        dualWrite.placeOrder(order(id.getFirst()));   // returns normally: the send fails later, in the background
        kafka.flush();                                // waits until the producer has given up on the record
        outage.end();

        assertThat(ordersSaved(id)).as("orders saved").isEqualTo(1);
        assertThat(onTopic(id)).as("records of " + id.getFirst() + " on the topic").isEmpty();
    }

    @Test
    @DisplayName("Dual write: the stock check fails after the send, the order rolls back and its OrderPlaced is on the topic anyway")
    void ghostEvent() {
        List<String> id = newOrderIds("t1b", 1);
        stockIs(0);

        assertThatThrownBy(() -> dualWrite.placeOrder(order(id.getFirst()))).isInstanceOf(DataIntegrityViolationException.class);
        kafka.flush();

        assertThat(ordersSaved(id)).as("orders saved").isZero();
        assertThat(onTopic(id)).as("records of " + id.getFirst() + " on the topic")
                .extracting(seen -> seen.event().type()).containsExactly(EventType.PLACED);
    }
}
