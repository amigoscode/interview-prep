package com.amigoscode.sqsdlq.sqs;

import org.springframework.stereotype.Component;

/**
 * The alarm on the dead-letter queue. In production this is a CloudWatch alarm on the dead-letter
 * queue's ApproximateNumberOfMessagesVisible; here it reads the same number with GetQueueAttributes.
 */
@Component
public class DeadLetterAlarm {

    public enum Level { OK, ALARM }

    /** The alarm's state, and the number of messages in the dead-letter queue it was based on. */
    public record State(Level level, int messages) {
    }

    private final Queues queues;

    public DeadLetterAlarm(Queues queues) {
        this.queues = queues;
    }

    public State check(EventQueue queue) {
        QueueStats deadLetters = queues.stats(queue.deadLetterUrl());
        int messages = deadLetters.visible() + deadLetters.notVisible();
        // A few failures are normal. Only wake someone up when they start to pile up.
        return new State(messages >= 10 ? Level.ALARM : Level.OK, messages);
    }
}
