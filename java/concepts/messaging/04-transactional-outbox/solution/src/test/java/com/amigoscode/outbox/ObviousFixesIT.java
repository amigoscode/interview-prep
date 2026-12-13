package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Documents the two obvious fixes and the hole each one leaves. These pass in start/ and in
 * solution/: AfterCommitOrderService and KafkaTransactionOrderService stay as they are.
 */
@Tag("task2")
class ObviousFixesIT extends IntegrationTest {

    @Test
    @DisplayName("After commit: an order that rolls back sends nothing, so the ghost event is gone")
    void afterCommitHasNoGhost() {
        List<String> id = newOrderIds("t2a", 1);
        stockIs(0);

        assertThatThrownBy(() -> afterCommit.placeOrder(order(id.getFirst()))).isInstanceOf(DataIntegrityViolationException.class);
        kafka.flush();

        assertThat(ordersSaved(id)).as("orders saved").isZero();
        assertThat(onTopic(id)).as("records of " + id.getFirst() + " on the topic").isEmpty();
    }

    @Test
    @DisplayName("After commit: the service dies between the commit and the send, the order is saved and its event is lost")
    void afterCommitLosesTheEventOnACrash() {
        List<String> id = newOrderIds("t2b", 1);
        crashes.arm(CrashSwitch.Point.AFTER_COMMIT_BEFORE_SEND, 1);

        catchThrowable(() -> afterCommit.placeOrder(order(id.getFirst())));
        kafka.flush();

        assertThat(crashes.crashes(CrashSwitch.Point.AFTER_COMMIT_BEFORE_SEND)).as("crashes after the commit").isEqualTo(1);
        assertThat(ordersSaved(id)).as("orders saved").isEqualTo(1);
        assertThat(onTopic(id)).as("records of " + id.getFirst() + " on the topic").isEmpty();
    }

    @Test
    @DisplayName("Kafka transaction: an order that rolls back aborts the Kafka transaction, a read_committed consumer sees nothing")
    void kafkaTransactionAbortsWithTheDatabase() {
        List<String> id = newOrderIds("t2c", 1);
        stockIs(0);

        assertThatThrownBy(() -> kafkaTransaction.placeOrder(order(id.getFirst()))).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(ordersSaved(id)).as("orders saved").isZero();
        assertThat(onTopic(id, "read_committed")).as("records of " + id.getFirst() + " a read_committed consumer sees").isEmpty();
    }

    @Test
    @DisplayName("Kafka transaction committed first: the stock check fails afterwards, the order rolls back and a read_committed consumer still sees OrderPlaced")
    void kafkaFirstLeavesAGhost() {
        List<String> id = newOrderIds("t2d", 1);
        stockIs(0);

        assertThatThrownBy(() -> kafkaTransaction.placeOrderKafkaFirst(order(id.getFirst()))).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(ordersSaved(id)).as("orders saved").isZero();
        assertThat(onTopic(id, "read_committed")).as("records of " + id.getFirst() + " a read_committed consumer sees")
                .extracting(seen -> seen.event().type()).containsExactly(EventType.PLACED);
    }

    @Test
    @DisplayName("Kafka transaction: Kafka refuses the record, the database commits first and the Kafka commit fails: order saved, event lost")
    void kafkaTransactionCommitsTwice() {
        List<String> id = newOrderIds("t2e", 1);
        outage.start();

        Throwable error = catchThrowable(() -> kafkaTransaction.placeOrder(order(id.getFirst())));
        outage.end();

        assertThat(error).as("what the caller of placeOrder got").isNotNull();
        assertThat(ordersSaved(id)).as("orders saved, although the caller got an error").isEqualTo(1);
        assertThat(onTopic(id, "read_committed")).as("records of " + id.getFirst() + " a read_committed consumer sees").isEmpty();
    }
}
