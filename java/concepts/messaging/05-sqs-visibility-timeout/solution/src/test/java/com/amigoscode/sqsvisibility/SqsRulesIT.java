package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsvisibility.sqs.QueueStats;
import com.amigoscode.sqsvisibility.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiptHandleIsInvalidException;

/**
 * Task 1. These pass from the start: they talk to the queue directly, not through the worker, and
 * pin down the rules of SQS that the worker has to play by.
 */
@Tag("task1")
class SqsRulesIT extends IntegrationTest {

    @Test
    @DisplayName("SQS: a received message is in flight: hidden from every other receive, counted in ApproximateNumberOfMessagesNotVisible")
    void aReceivedMessageIsHidden() {
        send("INV-0001");

        List<Message> first = receiveDirectly(0);
        List<Message> second = receiveDirectly(0);

        assertThat(first).as("first receive").hasSize(1);
        assertThat(second).as("second receive, while the first one holds the message").isEmpty();
        QueueStats stats = queueStats();
        assertThat(stats.visible()).as("ApproximateNumberOfMessages").isZero();
        assertThat(stats.notVisible()).as("ApproximateNumberOfMessagesNotVisible").isEqualTo(1);
    }

    @Test
    @DisplayName("SQS: a message that is not deleted comes back after the visibility timeout, with receive count 2 and a new receipt handle")
    void anUndeletedMessageComesBack() {
        send("INV-0001");
        Message first = receiveDirectly(0).getFirst();

        Message again = receiveAgain();

        assertThat(again.messageId()).as("same message").isEqualTo(first.messageId());
        assertThat(receiveCount(first)).as("receive count the first time").isEqualTo(1);
        assertThat(receiveCount(again)).as("receive count the second time").isEqualTo(2);
        assertThat(again.receiptHandle()).as("receipt handle the second time").isNotEqualTo(first.receiptHandle());
    }

    @Test
    @DisplayName("SQS: a deleted message is gone for good: a receive that waits longer than the visibility timeout gets nothing")
    void aDeletedMessageNeverComesBack() {
        send("INV-0001");
        Message message = receiveDirectly(0).getFirst();

        sqs.deleteMessage(b -> b.queueUrl(queue.url()).receiptHandle(message.receiptHandle()));

        assertThat(queueStats().isEmpty()).as("queue empty: nothing visible, nothing in flight").isTrue();
        assertThat(receiveDirectly(VISIBILITY_TIMEOUT + 1)).as("receive after the visibility timeout").isEmpty();
    }

    @Test
    @DisplayName("ElasticMQ: a delete with an old receipt handle, after the message was received again, is refused (ReceiptHandleIsInvalid) and the message stays")
    void anOldReceiptHandleCannotDelete() {
        send("INV-0001");
        Message first = receiveDirectly(0).getFirst();
        Message again = receiveAgain();

        assertThatThrownBy(() -> sqs.deleteMessage(b -> b.queueUrl(queue.url()).receiptHandle(first.receiptHandle())))
                .as("delete with the receipt handle of the first receive")
                .isInstanceOf(ReceiptHandleIsInvalidException.class);
        assertThat(queueStats().notVisible()).as("message still in flight after the refused delete").isEqualTo(1);

        sqs.deleteMessage(b -> b.queueUrl(queue.url()).receiptHandle(again.receiptHandle()));
        assertThat(queueStats().isEmpty()).as("queue empty after a delete with the newest receipt handle").isTrue();
    }

    /** Receives until the message comes back, which happens when its visibility timeout runs out. */
    private Message receiveAgain() {
        AtomicReference<Message> again = new AtomicReference<>();
        await().atMost(Duration.ofSeconds(15)).until(() -> {
            List<Message> messages = receiveDirectly(1);
            if (messages.isEmpty()) {
                return false;
            }
            again.set(messages.getFirst());
            return true;
        });
        return again.get();
    }
}
