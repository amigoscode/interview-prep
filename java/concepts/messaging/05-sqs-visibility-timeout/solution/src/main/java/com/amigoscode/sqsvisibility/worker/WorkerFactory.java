package com.amigoscode.sqsvisibility.worker;

import com.amigoscode.sqsvisibility.job.InvoiceEmailJob;
import com.amigoscode.sqsvisibility.sqs.JobQueue;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

/** Builds workers. Every worker gets the same SqsClient and the same job, like instances of one service. */
@Component
public class WorkerFactory {

    private final SqsClient sqs;
    private final InvoiceEmailJob job;

    public WorkerFactory(SqsClient sqs, InvoiceEmailJob job) {
        this.sqs = sqs;
        this.job = job;
    }

    public InvoiceWorker create(String name, JobQueue queue, WorkerSettings settings) {
        return new InvoiceWorker(name, sqs, queue, job, settings);
    }
}
