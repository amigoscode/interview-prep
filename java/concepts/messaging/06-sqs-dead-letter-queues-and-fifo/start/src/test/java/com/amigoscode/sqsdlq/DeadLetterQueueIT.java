package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.Outcome;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("task2")
class DeadLetterQueueIT extends IntegrationTest {

    @Test
    @DisplayName("Redrive policy: the source queue's RedrivePolicy names the dead-letter queue's ARN, with maxReceiveCount 3")
    void theSourceQueueHasARedrivePolicy() {
        EventQueue queue = standardQueue();

        String policy = queues.attributes(queue.url()).get("RedrivePolicy");

        assertThat(policy).as("RedrivePolicy attribute of the source queue").isNotNull();
        JsonNode json = JsonMapper.builder().build().readTree(policy);
        assertThat(json.path("deadLetterTargetArn").asString()).as("deadLetterTargetArn").isEqualTo(queue.deadLetterArn());
        assertThat(json.path("maxReceiveCount").asString()).as("maxReceiveCount").isEqualTo("3");
    }

    @Test
    @DisplayName("A malformed message is received exactly 3 times, then moved to the dead-letter queue; the source queue ends empty")
    void aPoisonMessageMovesAfterThreeReceives() {
        EventQueue queue = standardQueue();
        publishMalformed(queue, "EVT-0001", "ACC-01");

        run(worker("worker-1", queue));
        awaitUntil(() -> stats(queue.deadLetterUrl()).visible() == 1 || attempts("EVT-0001") >= 5);

        assertThat(attempts("EVT-0001", Outcome.FAILED)).as("failed attempts at EVT-0001").isEqualTo(3);
        assertThat(stats(queue.deadLetterUrl()).visible()).as("messages in the dead-letter queue").isEqualTo(1);
        assertThat(stats(queue.url()).isEmpty()).as("source queue empty").isTrue();
    }

    @Test
    @DisplayName("The message in the dead-letter queue is the original: same message id, same body, and DeadLetterQueueSourceArn names the source queue")
    void theDeadLetterIsTheOriginalMessage() {
        EventQueue queue = standardQueue();
        String messageId = publishMalformed(queue, "EVT-0001", "ACC-01");

        run(worker("worker-1", queue));
        awaitUntil(() -> stats(queue.deadLetterUrl()).visible() == 1 || attempts("EVT-0001") >= 5);

        List<Message> deadLetters = this.deadLetters.peek(queue);
        assertThat(deadLetters).as("messages in the dead-letter queue").hasSize(1);
        Message deadLetter = deadLetters.getFirst();
        assertThat(deadLetter.messageId()).as("message id").isEqualTo(messageId);
        assertThat(deadLetter.body()).as("body").isEqualTo(malformedBody("EVT-0001", "ACC-01"));
        assertThat(deadLetter.attributesAsStrings().get("DeadLetterQueueSourceArn")).as("DeadLetterQueueSourceArn")
                .isEqualTo(queue.arn());
    }

    @Test
    @DisplayName("One poison message stops nobody: 3 workers, 20 events, 19 applied with the right balances, 1 in the dead-letter queue")
    void onePoisonMessageStopsNobody() {
        EventQueue queue = standardQueue();
        for (int n = 1; n <= 20; n++) {
            if (n == 2) {
                publishMalformed(queue, eventId(n), account(2));
            } else {
                publish(queue, AccountEvent.deposit(eventId(n), account((n - 1) % 5 + 1), 100));
            }
        }

        run(worker("worker-1", queue), worker("worker-2", queue), worker("worker-3", queue));
        awaitUntil(() -> (stats(queue.deadLetterUrl()).visible() == 1 && applied() == 19) || attempts("EVT-0002") >= 5);

        assertThat(applied()).as("events applied").isEqualTo(19);
        assertThat(balance("ACC-02")).as("balance of ACC-02 (3 deposits, the 4th was the broken one)").isEqualTo(300);
        assertThat(balance("ACC-01")).as("balance of ACC-01").isEqualTo(400);
        assertThat(stats(queue.deadLetterUrl()).visible()).as("messages in the dead-letter queue").isEqualTo(1);
    }

    @Test
    @DisplayName("maxReceiveCount 3 is the limit: an event that fails twice is applied on its 3rd receive; one that fails 3 times goes to the dead-letter queue")
    void threeReceivesAreAllowed() {
        EventQueue queue = standardQueue();
        fraud.failAlways("EVT-0001");
        fraud.failFirstAttempts("EVT-0002", 2);
        publish(queue, AccountEvent.deposit("EVT-0001", "ACC-01", 100));
        publish(queue, AccountEvent.deposit("EVT-0002", "ACC-02", 50));

        run(worker("worker-1", queue));
        awaitUntil(() -> (stats(queue.deadLetterUrl()).visible() == 1 && applied("EVT-0002") == 1)
                || attempts("EVT-0001") >= 5);

        assertThat(attempts("EVT-0001")).as("attempts at EVT-0001, which always fails").isEqualTo(3);
        assertThat(stats(queue.deadLetterUrl()).visible()).as("messages in the dead-letter queue").isEqualTo(1);
        assertThat(jdbc.queryForObject("select receive_count from event_attempt where label = 'EVT-0002' and outcome = 'APPLIED'",
                Integer.class)).as("receive count when EVT-0002 was applied").isEqualTo(3);
        assertThat(balance("ACC-02")).as("balance of ACC-02").isEqualTo(50);
    }
}
