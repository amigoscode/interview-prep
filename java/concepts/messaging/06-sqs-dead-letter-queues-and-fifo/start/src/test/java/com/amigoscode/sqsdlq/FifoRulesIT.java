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
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Task 7. These pass from the start: they make their own FIFO queues straight through the SDK and pin
 * down the rules of message groups, deduplication, and what a batch does next to a poison message.
 */
@Tag("task7")
class FifoRulesIT extends IntegrationTest {

    @Test
    @DisplayName("SQS FIFO: while a message is in flight, the rest of its group is held back; other groups are still handed out")
    void aMessageInFlightHoldsBackItsGroup() {
        String queue = fifo("rules-" + UUID.randomUUID(), Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, "30"));
        send(queue, "A1", "A", "a1");
        send(queue, "A2", "A", "a2");
        send(queue, "B1", "B", "b1");

        Message a1 = receiveDirectly(queue, 1, 0).getFirst();
        List<String> whileA1IsInFlight = bodies(receiveDirectly(queue, 10, 0));
        sqs.deleteMessage(b -> b.queueUrl(queue).receiptHandle(a1.receiptHandle()));
        List<String> afterA1IsDeleted = bodies(receiveDirectly(queue, 10, 0));

        assertThat(a1.body()).as("first receive").isEqualTo("A1");
        assertThat(whileA1IsInFlight).as("second receive, A1 in flight").containsExactly("B1");
        assertThat(afterA1IsDeleted).as("third receive, A1 deleted").containsExactly("A2");
    }

    @Test
    @DisplayName("SQS FIFO: a second send with the same MessageDeduplicationId is accepted (same MessageId back) but not stored, even after the first was deleted")
    void aDuplicateIsDropped() {
        String queue = fifo("rules-" + UUID.randomUUID(), Map.of(QueueAttributeName.VISIBILITY_TIMEOUT, "30"));

        String first = send(queue, "deposit 100", "ACC-01", "EVT-0001");
        String second = send(queue, "deposit 100, sent again", "ACC-01", "EVT-0001");
        int storedAfterTwoSends = stats(queue).visible();
        Message message = receiveDirectly(queue, 10, 0).getFirst();
        sqs.deleteMessage(b -> b.queueUrl(queue).receiptHandle(message.receiptHandle()));
        send(queue, "deposit 100, sent a third time", "ACC-01", "EVT-0001");

        assertThat(second).as("MessageId of the second send").isEqualTo(first);
        assertThat(storedAfterTwoSends).as("messages stored after two sends").isEqualTo(1);
        assertThat(message.body()).as("the stored message").isEqualTo("deposit 100");
        assertThat(stats(queue).total()).as("messages stored after the first was deleted and it was sent again").isZero();
    }

    @Test
    @DisplayName("SQS FIFO: a message received in the same batch as a failing one, and not deleted, collects receives too, and follows it into the dead-letter queue")
    void aBatchFollowsThePoison() {
        String name = "rules-" + UUID.randomUUID();
        String deadLetter = fifo(name + "-dlq", Map.of());
        String queue = fifo(name, Map.of(
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(VISIBILITY_TIMEOUT),
                QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + arnOf(deadLetter) + "\",\"maxReceiveCount\":\"2\"}"));
        send(queue, "A1 always fails", "A", "a1");
        send(queue, "A2 is fine", "A", "a2");

        for (int round = 1; round <= 2; round++) {
            awaitUntil(() -> stats(queue).visible() == 2);
            List<Message> batch = receiveDirectly(queue, 10, 0);
            assertThat(bodies(batch)).as("batch " + round).containsExactly("A1 always fails", "A2 is fine");
            // A1 fails. A2 is not handled, to keep the order, so it is not deleted either.
        }
        awaitUntil(() -> stats(queue).visible() == 2);
        receiveDirectly(queue, 10, 0);

        awaitUntil(() -> stats(deadLetter).visible() == 2);
        assertThat(bodies(receiveDirectly(deadLetter, 10, 0))).as("dead-letter queue")
                .containsExactlyInAnyOrder("A1 always fails", "A2 is fine");
    }

    private String fifo(String name, Map<QueueAttributeName, String> attributes) {
        Map<QueueAttributeName, String> all = new java.util.HashMap<>(attributes);
        all.put(QueueAttributeName.FIFO_QUEUE, "true");
        return createQueueDirectly(name + ".fifo", all);
    }

    private String send(String queue, String body, String group, String deduplicationId) {
        return sqs.sendMessage(b -> b.queueUrl(queue).messageBody(body)
                .messageGroupId(group).messageDeduplicationId(deduplicationId)).messageId();
    }

    private static List<String> bodies(List<Message> messages) {
        return messages.stream().map(Message::body).toList();
    }
}
