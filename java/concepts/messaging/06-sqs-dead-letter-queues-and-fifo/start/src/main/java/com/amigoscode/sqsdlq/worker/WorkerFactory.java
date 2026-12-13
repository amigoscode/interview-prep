package com.amigoscode.sqsdlq.worker;

import com.amigoscode.sqsdlq.account.AccountEventHandler;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

/** Builds workers. Every worker gets the same SqsClient and the same handler, like instances of one service. */
@Component
public class WorkerFactory {

    private final SqsClient sqs;
    private final AccountEventHandler handler;

    public WorkerFactory(SqsClient sqs, AccountEventHandler handler) {
        this.sqs = sqs;
        this.handler = handler;
    }

    public EventWorker create(String name, EventQueue queue, WorkerSettings settings) {
        return new EventWorker(name, sqs, queue, handler, settings);
    }
}
