package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.support.IntegrationTest;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import com.amigoscode.sqsvisibility.worker.WorkerSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 6. The same job reaches the workers twice, as SQS allows ("at-least-once delivery"). */
@Tag("task6")
class IdempotentJobIT extends IntegrationTest {

    private static final WorkerSettings ONE_AT_A_TIME = WorkerSettings.defaults().withWaitTimeSeconds(1).withMaxMessages(1);

    @Test
    @DisplayName("Idempotent: the same job delivered twice, one after the other: 1 e-mail; the second delivery is skipped and deleted")
    void aSecondDeliveryIsSkipped() {
        send("INV-0001");
        send("INV-0001");
        InvoiceWorker worker = worker("worker-1", ONE_AT_A_TIME);

        run(worker);
        awaitQueueEmpty();

        assertThat(emailsSent("INV-0001")).as("e-mails sent for INV-0001").isEqualTo(1);
        assertThat(runs(Outcome.SKIPPED_DUPLICATE)).as("runs skipped as already done").isEqualTo(1);
        assertThat(worker.stats().deleted()).as("messages deleted").isEqualTo(2);
    }

    @Test
    @DisplayName("Idempotent: two workers get the two copies of a job at the same moment: 1 e-mail (checking and claiming is one atomic step)")
    void twoCopiesAtTheSameMomentSendOnce() {
        renderer.everyoneMeets(2);
        send("INV-0001");
        send("INV-0001");

        run(worker("worker-1", ONE_AT_A_TIME), worker("worker-2", ONE_AT_A_TIME));
        awaitQueueEmpty();

        assertThat(emailsSent("INV-0001")).as("e-mails sent for INV-0001").isEqualTo(1);
        assertThat(runs(Outcome.SKIPPED_DUPLICATE)).as("runs skipped as already done").isEqualTo(1);
    }

    @Test
    @DisplayName("Idempotent: a crash releases the claim: 3 jobs that crash once are all sent on the retry, with one processed_job row each")
    void aCrashReleasesTheClaim() {
        renderer.crashOnFirstAttempt("INV-0001", "INV-0002", "INV-0003");
        sendJobs(3);

        run(worker("worker-1"));
        awaitQueueEmpty();

        assertThat(emailsSent()).as("e-mails sent").isEqualTo(3);
        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from processed_job", Integer.class))
                .as("rows in processed_job").isEqualTo(3);
    }

    @Test
    @DisplayName("Idempotent: 20 jobs, 4 of them sent twice by the producer, 3 workers: 20 e-mails, 4 skipped, 24 messages deleted")
    void duplicatesUnderLoadSendOnce() {
        for (String jobId : sendJobs(20)) {
            if (jobId.endsWith("5") || jobId.endsWith("0")) {
                send(jobId);
            }
        }
        InvoiceWorker[] workers = {worker("worker-1"), worker("worker-2"), worker("worker-3")};

        run(workers);
        awaitQueueEmpty();

        assertThat(emailsSent()).as("e-mails sent").isEqualTo(20);
        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(20);
        assertThat(runs(Outcome.SKIPPED_DUPLICATE)).as("runs skipped as already done").isEqualTo(4);
        int deleted = 0;
        for (InvoiceWorker worker : workers) {
            deleted += worker.stats().deleted();
        }
        assertThat(deleted).as("messages deleted").isEqualTo(24);
    }
}
