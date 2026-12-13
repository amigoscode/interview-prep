package com.amigoscode.sqsdlq.sqs;

import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** What you do with a dead-letter queue: look inside it, and send its messages back once the bug is fixed. */
@Component
public class DeadLetters {

    private final SqsClient sqs;

    public DeadLetters(SqsClient sqs) {
        this.sqs = sqs;
    }

    /**
     * Moves every message in the dead-letter queue back to the source queue, so the workers try them
     * again. Returns how many messages were waiting in the dead-letter queue when it started.
     *
     * <p>StartMessageMoveTask: SQS moves the messages itself, in the background, and deletes each one
     * from the dead-letter queue as it moves it. Nothing is copied: a message is either still in the
     * dead-letter queue or back in the source queue. Wait for the dead-letter queue to empty before you
     * call it done.
     */
    public int redrive(EventQueue queue) {
        String waiting = sqs.getQueueAttributes(b -> b
                .queueUrl(queue.deadLetterUrl())
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
                .attributes().get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES);
        sqs.startMessageMoveTask(b -> b
                .sourceArn(queue.deadLetterArn())
                .destinationArn(queue.arn()));
        return Integer.parseInt(waiting);
    }

    /**
     * Up to 10 messages in the dead-letter queue, with their attributes, left where they are.
     * A peek is a receive with a visibility timeout of 0: the messages stay visible, but each one's
     * receive count goes up by one, exactly as when you "poll for messages" in the SQS console.
     */
    public List<Message> peek(EventQueue queue) {
        return sqs.receiveMessage(b -> b
                .queueUrl(queue.deadLetterUrl())
                .maxNumberOfMessages(10)
                .visibilityTimeout(0)
                .messageSystemAttributeNames(MessageSystemAttributeName.ALL)).messages();
    }
}
