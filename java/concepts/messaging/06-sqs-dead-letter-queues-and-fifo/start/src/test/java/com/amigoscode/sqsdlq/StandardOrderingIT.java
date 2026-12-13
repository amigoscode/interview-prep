package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import com.amigoscode.sqsdlq.worker.WorkerSettings;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 5. These pass from the start and stay green: a standard queue does not keep order, and no
 * change to the consumer makes it. They show the two ways the order breaks.
 */
@Tag("task5")
class StandardOrderingIT extends IntegrationTest {

    @Test
    @DisplayName("Standard queue: a deposit that fails once comes back after the withdrawal behind it; the withdrawal is declined and the balance ends at 100, not 40")
    void aRetryOvertakes() {
        EventQueue queue = standardQueue();
        fraud.failFirstAttempts("EVT-0001", 1);
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        publish(queue, AccountEvent.withdraw("EVT-0002", "ACC-01", 60));

        run(worker("worker-1", queue));
        awaitUntil(() -> history("ACC-01").size() == 2);

        assertThat(history("ACC-01")).as("ACC-01 in the order it was handled")
                .containsExactly("WITHDRAW DECLINED", "DEPOSIT APPLIED");
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(100);
    }

    @Test
    @DisplayName("Standard queue, two workers: while worker-1 is still busy with the deposit, worker-2 takes the withdrawal behind it and declines it")
    void twoWorkersOvertake() {
        EventQueue queue = standardQueue(LONG_VISIBILITY_TIMEOUT);
        fraud.holdUntilReleased("EVT-0001");
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        publish(queue, AccountEvent.withdraw("EVT-0002", "ACC-01", 60));
        WorkerSettings oneAtATime = WorkerSettings.forQueue(queue).withWaitTimeSeconds(1).withMaxMessages(1);

        run(worker("worker-1", queue, oneAtATime), worker("worker-2", queue, oneAtATime));
        awaitUntil(() -> history("ACC-01").size() == 1);
        List<String> whileTheDepositIsHeld = history("ACC-01");
        fraud.release();
        awaitUntil(() -> history("ACC-01").size() == 2);

        assertThat(whileTheDepositIsHeld).as("ACC-01 while the deposit is held").containsExactly("WITHDRAW DECLINED");
        assertThat(history("ACC-01")).as("ACC-01 in the order it was handled")
                .containsExactly("WITHDRAW DECLINED", "DEPOSIT APPLIED");
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(100);
    }
}
