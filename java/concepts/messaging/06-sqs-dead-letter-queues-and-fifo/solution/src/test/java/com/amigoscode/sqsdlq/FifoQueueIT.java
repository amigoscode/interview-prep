package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;

@Tag("task6")
class FifoQueueIT extends IntegrationTest {

    @Test
    @DisplayName("FIFO queue: its name ends in .fifo, FifoQueue is true, and its dead-letter queue is a FIFO queue too")
    void itIsAFifoQueue() {
        EventQueue queue = fifoQueue();

        Map<String, String> source = queues.attributes(queue.url());
        Map<String, String> deadLetter = queues.attributes(queue.deadLetterUrl());

        assertThat(queue.name()).as("queue name").endsWith(".fifo");
        assertThat(source.get("FifoQueue")).as("FifoQueue of the source queue").isEqualTo("true");
        assertThat(queue.deadLetterName()).as("dead-letter queue name").endsWith(".fifo");
        assertThat(deadLetter.get("FifoQueue")).as("FifoQueue of the dead-letter queue").isEqualTo("true");
        assertThat(source.get("RedrivePolicy")).as("RedrivePolicy of the source queue").contains(queue.deadLetterArn());
    }

    @Test
    @DisplayName("FIFO, in order per account: 20 accounts, deposit then withdrawal, 7 deposits fail once, 3 workers: no withdrawal declined, every balance 40")
    void inOrderPerAccount() {
        EventQueue queue = fifoQueue();
        for (int a = 1; a <= 20; a++) {
            String deposit = eventId(2 * a - 1);
            if (a % 3 == 1) {
                fraud.failFirstAttempts(deposit, 1);
            }
            publish(queue, AccountEvent.deposit(deposit, account(a), 100));
            publish(queue, AccountEvent.withdraw(eventId(2 * a), account(a), 60));
        }

        run(worker("worker-1", queue), worker("worker-2", queue), worker("worker-3", queue));
        awaitUntil(() -> jdbc.queryForObject("select count(*) from ledger_entry", Integer.class) == 40);

        assertThat(jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'DECLINED'", Integer.class))
                .as("withdrawals declined").isZero();
        assertThat(jdbc.queryForObject("select count(*) from event_attempt where outcome = 'FAILED'", Integer.class))
                .as("deposits that failed once and were retried").isEqualTo(7);
        for (int a = 1; a <= 20; a++) {
            assertThat(balance(account(a))).as("balance of " + account(a)).isEqualTo(40);
        }
    }

    @Test
    @DisplayName("FIFO, parallel across accounts: while ACC-01's deposit is held in a worker, ACC-02's deposit and withdrawal are both applied, and ACC-01's withdrawal waits")
    void aMessageInFlightBlocksOnlyItsOwnGroup() {
        EventQueue queue = fifoQueue(LONG_VISIBILITY_TIMEOUT);
        fraud.holdUntilReleased("EVT-0001");
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        publish(queue, AccountEvent.withdraw("EVT-0002", "ACC-01", 60));
        publish(queue, AccountEvent.deposit("EVT-0003", "ACC-02", 100));
        publish(queue, AccountEvent.withdraw("EVT-0004", "ACC-02", 60));

        run(worker("worker-1", queue), worker("worker-2", queue));
        awaitUntil(() -> history("ACC-02").size() == 2);
        int withdrawalAttemptsWhileHeld = attempts("EVT-0002");
        fraud.release();
        awaitUntil(() -> history("ACC-01").size() == 2);

        assertThat(withdrawalAttemptsWhileHeld).as("attempts at ACC-01's withdrawal while its deposit was held").isZero();
        assertThat(history("ACC-02")).as("ACC-02").containsExactly("DEPOSIT APPLIED", "WITHDRAW APPLIED");
        assertThat(history("ACC-01")).as("ACC-01").containsExactly("DEPOSIT APPLIED", "WITHDRAW APPLIED");
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(40);
    }

    @Test
    @DisplayName("FIFO deduplication: the same event sent twice within 5 minutes is stored once (same MessageId back), and applied once")
    void aDuplicateSendIsDropped() {
        EventQueue queue = fifoQueue();

        String first = publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        String second = publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));

        assertThat(second).as("MessageId of the second send").isEqualTo(first);
        assertThat(stats(queue.url()).visible()).as("messages in the queue").isEqualTo(1);
        run(worker("worker-1", queue));
        awaitQuiet(queue);
        assertThat(attempts("EVT-0001")).as("attempts at EVT-0001").isEqualTo(1);
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(100);
    }

    @Test
    @DisplayName("FIFO and a poison message: a malformed message at the head of ACC-02 holds back ACC-02's later events until it moves to the dead-letter queue after 3 receives; then they are applied, and ACC-01 never waits")
    void aPoisonMessageBlocksItsGroupUntilItIsDeadLettered() {
        EventQueue queue = fifoQueue();
        publishMalformed(queue, "EVT-0001", "ACC-02");
        publish(queue, AccountEvent.deposit("EVT-0002", "ACC-02", 100));
        publish(queue, AccountEvent.deposit("EVT-0003", "ACC-02", 50));
        publish(queue, AccountEvent.deposit("EVT-0004", "ACC-01", 100));

        run(worker("worker-1", queue), worker("worker-2", queue));
        Snapshot stuck = await().atMost(Duration.ofSeconds(30)).until(this::snapshot, s -> s.poisonAttempts() >= 2);
        awaitUntil(() -> (stats(queue.deadLetterUrl()).visible() == 1 && balance("ACC-02") == 150)
                || attempts("EVT-0001") >= 5);

        assertThat(stuck.acc02Attempts()).as("attempts at ACC-02's other events while the poison had failed "
                + stuck.poisonAttempts() + " times").isZero();
        assertThat(stuck.acc01Applied()).as("ACC-01's deposit applied by then").isEqualTo(1);
        assertThat(attempts("EVT-0001")).as("attempts at the poison").isEqualTo(3);
        List<Message> deadLetters = this.deadLetters.peek(queue);
        assertThat(deadLetters).as("messages in the dead-letter queue").hasSize(1);
        assertThat(deadLetters.getFirst().body()).as("the dead letter").contains("EVT-0001");
        assertThat(balance("ACC-02")).as("balance of ACC-02").isEqualTo(150);
        assertThat(attempts("EVT-0002") + attempts("EVT-0003")).as("attempts at ACC-02's two good events").isEqualTo(2);
    }

    private record Snapshot(int poisonAttempts, int acc02Attempts, int acc01Applied) {
    }

    /** Three counts read by one statement, so they belong to the same moment. */
    private Snapshot snapshot() {
        return jdbc.queryForObject("""
                select (select count(*) from event_attempt where label = 'EVT-0001'),
                       (select count(*) from event_attempt where label in ('EVT-0002', 'EVT-0003')),
                       (select count(*) from ledger_entry where event_id = 'EVT-0004' and outcome = 'APPLIED')
                """, (rs, row) -> new Snapshot(rs.getInt(1), rs.getInt(2), rs.getInt(3)));
    }
}
