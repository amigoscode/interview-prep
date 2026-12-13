package com.amigoscode.sqsdlq.sqs;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.EventJson;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** The producer side: puts account events on the queue. */
@Component
public class EventPublisher {

    private final SqsClient sqs;

    public EventPublisher(SqsClient sqs) {
        this.sqs = sqs;
    }

    /** Sends one event as JSON. Returns the message id SQS gave it. */
    public String publish(EventQueue queue, AccountEvent event) {
        return send(queue, EventJson.write(event), event.accountId(), event.eventId());
    }

    /**
     * Sends a body exactly as it is: how a broken message gets onto the queue. The account and event
     * ids are what the producer knew when it sent it.
     */
    public String publishRaw(EventQueue queue, String body, String accountId, String eventId) {
        return send(queue, body, accountId, eventId);
    }

    private String send(EventQueue queue, String body, String accountId, String eventId) {
        SendMessageRequest.Builder request = SendMessageRequest.builder().queueUrl(queue.url()).messageBody(body);
        if (queue.fifo()) {
            // The group: messages with the same group id are handed out one after the other, in the
            // order they were sent. Different groups are independent. One group per account.
            request.messageGroupId(accountId);
            // The deduplication id: a second send with the same id within 5 minutes is accepted and
            // dropped. The event id, so a producer that retries a send does not create a second message.
            request.messageDeduplicationId(eventId);
        }
        return sqs.sendMessage(request.build()).messageId();
    }
}
