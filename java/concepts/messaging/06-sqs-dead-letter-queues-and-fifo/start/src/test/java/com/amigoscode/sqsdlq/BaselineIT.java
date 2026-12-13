package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.Outcome;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("baseline")
class BaselineIT extends IntegrationTest {

    @Test
    @DisplayName("Happy path: 10 deposits for 5 accounts: every event applied once, every balance right, both queues empty")
    void happyPath() {
        EventQueue queue = standardQueue();
        for (int n = 1; n <= 10; n++) {
            publish(queue, AccountEvent.deposit(eventId(n), account((n - 1) % 5 + 1), n <= 5 ? 100 : 50));
        }

        run(worker("worker-1", queue));
        awaitQuiet(queue);

        assertThat(applied()).as("events applied").isEqualTo(10);
        for (int a = 1; a <= 5; a++) {
            assertThat(balance(account(a))).as("balance of " + account(a)).isEqualTo(150);
        }
        assertThat(stats(queue.deadLetterUrl()).isEmpty()).as("dead-letter queue empty").isTrue();
    }

    @Test
    @DisplayName("A withdrawal larger than the balance is declined and its message deleted: a business 'no' is not a failure")
    void aDeclinedWithdrawalIsNotAFailure() {
        EventQueue queue = standardQueue();
        run(worker("worker-1", queue));
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 50));
        awaitUntil(() -> applied("EVT-0001") == 1);

        publish(queue, AccountEvent.withdraw("EVT-0002", "ACC-01", 80));
        awaitUntil(() -> attempts("EVT-0002") == 1);
        awaitQuiet(queue);

        assertThat(attempts("EVT-0002", Outcome.DECLINED)).as("attempts at EVT-0002 that declined it").isEqualTo(1);
        assertThat(attempts("EVT-0002")).as("attempts at EVT-0002: handled once, not retried").isEqualTo(1);
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(50);
    }
}
