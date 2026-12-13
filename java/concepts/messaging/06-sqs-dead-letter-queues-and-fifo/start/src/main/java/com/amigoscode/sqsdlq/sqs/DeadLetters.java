package com.amigoscode.sqsdlq.sqs;

import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/** What you do with a dead-letter queue: look inside it, and send its messages back once the bug is fixed. */
@Component
public class DeadLetters {

    private final SqsClient sqs;

    public DeadLetters(SqsClient sqs) {
        this.sqs = sqs;
    }

    /**
     * Copies every message in the dead-letter queue back to the source queue, so the workers try them
     * again. Returns how many messages it sent back.
     */
    public int redrive(EventQueue queue) {
        int sentBack = 0;
        while (true) {
            List<Message> messages = sqs.receiveMessage(b -> b.queueUrl(queue.deadLetterUrl()).maxNumberOfMessages(10)).messages();
            if (messages.isEmpty()) {
                return sentBack;
            }
            for (Message message : messages) {
                sqs.sendMessage(b -> b.queueUrl(queue.url()).messageBody(message.body()));
                sentBack++;
            }
        }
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
