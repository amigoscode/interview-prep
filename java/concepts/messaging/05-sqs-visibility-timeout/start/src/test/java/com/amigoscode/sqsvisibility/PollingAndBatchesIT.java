package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsvisibility.support.IntegrationTest;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import com.amigoscode.sqsvisibility.worker.WorkerSettings;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7. These use WorkerSettings.defaults() as it is, without the 1 second shortcut of the other tests. */
@Tag("task7")
class PollingAndBatchesIT extends IntegrationTest {

    @Test
    @DisplayName("Long polling: every receive asks SQS to wait up to 20 seconds for a message (WaitTimeSeconds=20)")
    void theWorkerUsesLongPolling() {
        send("INV-0001");
        InvoiceWorker worker = worker("worker-1", WorkerSettings.defaults());

        worker.pollOnce();

        assertThat(calls.lastReceive().waitTimeSeconds()).as("WaitTimeSeconds of the receive").isEqualTo(20);
    }

    @Test
    @DisplayName("Long polling: a job sent while the worker waits on an empty queue is returned by that same receive: no empty receives")
    void aWaitingReceiveGetsTheNextJob() throws Exception {
        InvoiceWorker worker = worker("worker-1", WorkerSettings.defaults());

        CompletableFuture<Integer> poll = CompletableFuture.supplyAsync(worker::pollOnce);
        await().atMost(Duration.ofSeconds(10)).until(() -> calls.receivesInFlight() >= 1 || poll.isDone());
        send("INV-0001");
        int received = poll.get(30, TimeUnit.SECONDS);

        assertThat(calls.lastReceive().waitTimeSeconds()).as("WaitTimeSeconds of the receive").isEqualTo(20);
        assertThat(received).as("messages returned by the one receive").isEqualTo(1);
        assertThat(worker.stats().emptyReceives()).as("empty receives").isZero();
    }

    @Test
    @DisplayName("Batch: one receive returns up to 10 messages: 10 waiting jobs are all handled by a single ReceiveMessage")
    void oneReceiveTakesTen() {
        sendJobs(10);
        InvoiceWorker worker = worker("worker-1", WorkerSettings.defaults());

        int received = worker.pollOnce();

        assertThat(received).as("messages returned by one receive").isEqualTo(10);
        assertThat(calls.count("ReceiveMessage")).as("ReceiveMessage calls").isEqualTo(1);
        assertThat(emailsSent()).as("e-mails sent").isEqualTo(10);
    }

    @Test
    @DisplayName("Batch: finished jobs are deleted with one DeleteMessageBatch call, not one DeleteMessage call each")
    void oneDeleteCallForTheBatch() {
        sendJobs(10);
        InvoiceWorker worker = worker("worker-1", WorkerSettings.defaults());

        worker.pollOnce();

        assertThat(calls.count("DeleteMessageBatch")).as("DeleteMessageBatch calls").isEqualTo(1);
        assertThat(calls.count("DeleteMessage")).as("DeleteMessage calls").isZero();
        assertThat(queueStats().isEmpty()).as("queue empty").isTrue();
    }

    @Test
    @DisplayName("Batch: in a batch of 10 where 2 jobs crash, only those 2 come back and are retried: 10 e-mails, none twice")
    void aCrashInABatchDoesNotDeleteIt() {
        renderer.crashOnFirstAttempt("INV-0003", "INV-0007");
        sendJobs(10);
        InvoiceWorker worker = worker("worker-1", WorkerSettings.defaults().withWaitTimeSeconds(1));

        run(worker);
        awaitQueueEmpty();

        assertThat(worker.stats().largestBatch()).as("most messages returned by one receive").isEqualTo(10);
        assertThat(emailsSent()).as("e-mails sent").isEqualTo(10);
        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(10);
        assertThat(receiveCountWhenSent("INV-0003")).as("receive count when INV-0003 was sent").isEqualTo(2);
        assertThat(receiveCountWhenSent("INV-0007")).as("receive count when INV-0007 was sent").isEqualTo(2);
    }
}
