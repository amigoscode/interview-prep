package com.amigoscode.sqsdlq;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsdlq.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Task 3. These pass from the start: they make their own queue pair straight through the SDK and pin
 * down what SQS does with a redrive policy.
 */
@Tag("task3")
class DeadLetterRulesIT extends IntegrationTest {

    @Test
    @DisplayName("SQS: with maxReceiveCount 3 the message is handed out 3 times; it is the 4th receive that moves it to the dead-letter queue")
    void theMoveHappensOnTheNextReceive() {
        String[] pair = queuePair(3);
        String source = pair[0];
        String deadLetter = pair[1];
        sqs.sendMessage(b -> b.queueUrl(source).messageBody("always fails"));

        for (int expected = 1; expected <= 3; expected++) {
            awaitUntil(() -> stats(source).visible() == 1);
            List<Message> messages = receiveDirectly(source, 1, 0);
            assertThat(messages).as("receive " + expected).hasSize(1);
            assertThat(receiveCount(messages.getFirst())).as("receive count on receive " + expected).isEqualTo(expected);
        }
        awaitUntil(() -> stats(source).visible() == 1);
        assertThat(stats(deadLetter).total()).as("dead-letter queue after 3 receives, before the 4th").isZero();

        List<Message> fourth = receiveDirectly(source, 1, 1);

        assertThat(fourth).as("what the 4th receive returns").isEmpty();
        assertThat(stats(deadLetter).visible()).as("dead-letter queue after the 4th receive").isEqualTo(1);
        assertThat(stats(source).total()).as("source queue after the 4th receive").isZero();
    }

    @Test
    @DisplayName("SQS: the copy in the dead-letter queue keeps its message id, its body and its original SentTimestamp (standard queues: the retention clock does not restart)")
    void theDeadLetterKeepsItsIdentity() {
        String[] pair = queuePair(1);
        String source = pair[0];
        String deadLetter = pair[1];
        sqs.sendMessage(b -> b.queueUrl(source).messageBody("always fails"));
        Message first = receiveDirectly(source, 1, 1).getFirst();
        awaitUntil(() -> stats(source).visible() == 1);
        receiveDirectly(source, 1, 1); // moves it

        Message moved = receiveDirectly(deadLetter, 1, 1).getFirst();

        assertThat(moved.messageId()).as("message id").isEqualTo(first.messageId());
        assertThat(moved.body()).as("body").isEqualTo(first.body());
        assertThat(moved.attributes().get(MessageSystemAttributeName.SENT_TIMESTAMP)).as("SentTimestamp")
                .isEqualTo(first.attributes().get(MessageSystemAttributeName.SENT_TIMESTAMP));
        assertThat(moved.attributesAsStrings().get("DeadLetterQueueSourceArn")).as("DeadLetterQueueSourceArn")
                .isEqualTo(arnOf(source));
    }

    /** A source queue whose redrive policy points at a new dead-letter queue. Returns {source URL, dead-letter URL}. */
    private String[] queuePair(int maxReceiveCount) {
        String name = "rules-" + UUID.randomUUID();
        String deadLetter = createQueueDirectly(name + "-dlq", Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, "1"));
        String source = createQueueDirectly(name, Map.of(
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(VISIBILITY_TIMEOUT),
                QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + arnOf(deadLetter) + "\",\"maxReceiveCount\":\"" + maxReceiveCount + "\"}"));
        return new String[] {source, deadLetter};
    }
}
