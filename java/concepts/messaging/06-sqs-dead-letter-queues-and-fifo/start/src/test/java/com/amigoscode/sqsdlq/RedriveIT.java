package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.Outcome;
import com.amigoscode.sqsdlq.sqs.DeadLetterAlarm;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task4")
class RedriveIT extends IntegrationTest {

    @Test
    @DisplayName("The bug is fixed: a deposit paid in at a branch, with no reference, is applied")
    void aBranchDepositIsApplied() {
        EventQueue queue = standardQueue();
        publish(queue, AccountEvent.branchDeposit("EVT-0001", "ACC-01", 250));

        run(worker("worker-1", queue));
        awaitUntil(() -> applied("EVT-0001") == 1 || attempts("EVT-0001") >= 3);

        assertThat(attempts("EVT-0001", Outcome.FAILED)).as("failed attempts at EVT-0001").isZero();
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(250);
    }

    @Test
    @DisplayName("Redrive moves, it does not copy: once the events are applied, the dead-letter queue is empty (nothing visible, nothing in flight)")
    void redriveMovesTheMessages() {
        EventQueue queue = standardQueue();
        fraud.failAlways("EVT-0001", "EVT-0002");
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        publish(queue, AccountEvent.deposit("EVT-0002", "ACC-02", 50));
        run(worker("worker-1", queue));
        awaitUntil(() -> stats(queue.deadLetterUrl()).visible() == 2 || attempts("EVT-0001") >= 5);
        assertThat(stats(queue.deadLetterUrl()).visible()).as("messages in the dead-letter queue before the redrive").isEqualTo(2);

        fraud.reset(); // the fix is deployed
        int sentBack = deadLetters.redrive(queue);
        awaitUntil(() -> applied("EVT-0001") == 1 && applied("EVT-0002") == 1);

        assertThat(sentBack).as("messages the redrive sent back").isEqualTo(2);
        assertThat(stats(queue.deadLetterUrl()).total()).as("messages left in the dead-letter queue, visible or in flight").isZero();
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(100);
        assertThat(balance("ACC-02")).as("balance of ACC-02").isEqualTo(50);
    }

    @Test
    @DisplayName("Idempotent: the same event delivered twice (a redrive, plus a copy re-sent by hand) changes the balance once; the second is skipped and deleted")
    void theSameEventTwiceChangesTheBalanceOnce() {
        EventQueue queue = standardQueue();
        run(worker("worker-1", queue));
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        awaitUntil(() -> attempts("EVT-0001") == 1 && runningAttempts() == 0);

        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        awaitUntil(() -> attempts("EVT-0001") == 2);
        awaitQuiet(queue);

        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(100);
        assertThat(attempts("EVT-0001", Outcome.SKIPPED_DUPLICATE)).as("attempts skipped as duplicates").isEqualTo(1);
        assertThat(applied("EVT-0001")).as("ledger entries for EVT-0001").isEqualTo(1);
    }

    @Test
    @DisplayName("Dead-letter alarm: OK while the dead-letter queue is empty, ALARM as soon as one message is in it")
    void theAlarmFiresOnTheFirstDeadLetter() {
        EventQueue queue = standardQueue();
        assertThat(alarm.check(queue).level()).as("alarm with an empty dead-letter queue").isEqualTo(DeadLetterAlarm.Level.OK);
        publishMalformed(queue, "EVT-0001", "ACC-01");

        run(worker("worker-1", queue));
        awaitUntil(() -> stats(queue.deadLetterUrl()).visible() == 1 || attempts("EVT-0001") >= 5);

        DeadLetterAlarm.State state = alarm.check(queue);
        assertThat(state.messages()).as("messages the alarm counted").isEqualTo(1);
        assertThat(state.level()).as("alarm with one message in the dead-letter queue").isEqualTo(DeadLetterAlarm.Level.ALARM);
    }
}
