package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.sqs.QueueStats;
import com.amigoscode.sqsvisibility.support.IntegrationTest;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task2")
class DeleteAfterSuccessIT extends IntegrationTest {

    @Test
    @DisplayName("Delete after success: a job that crashes is not deleted; its message stays in flight until the visibility timeout")
    void aCrashedJobIsNotDeleted() {
        renderer.crashOnFirstAttempt("INV-0001");
        send("INV-0001");
        InvoiceWorker worker = worker("worker-1");

        worker.pollOnce();

        assertThat(worker.stats().crashes()).as("crashes").isEqualTo(1);
        assertThat(worker.stats().deleted()).as("messages deleted").isZero();
        QueueStats stats = queueStats();
        assertThat(stats.notVisible()).as("ApproximateNumberOfMessagesNotVisible right after the crash").isEqualTo(1);
        assertThat(emailsSent()).as("e-mails sent").isZero();
    }

    @Test
    @DisplayName("Delete after success: the crashed job comes back after the visibility timeout and is sent on the second attempt (receive count 2)")
    void aCrashedJobIsRetried() {
        renderer.crashOnFirstAttempt("INV-0001");
        send("INV-0001");

        run(worker("worker-1"));
        awaitQueueEmpty();

        assertThat(emailsSent("INV-0001")).as("e-mails sent for INV-0001").isEqualTo(1);
        assertThat(receiveCountWhenSent("INV-0001")).as("receive count of the run that sent it").isEqualTo(2);
        assertThat(runs(Outcome.CRASHED)).as("runs that crashed").isEqualTo(1);
    }

    @Test
    @DisplayName("Delete after success: 20 jobs, 3 crash once, 3 workers: 20 e-mails, none lost, none twice, 20 messages deleted")
    void noJobIsLostUnderLoad() {
        renderer.crashOnFirstAttempt("INV-0006", "INV-0012", "INV-0018");
        sendJobs(20);
        InvoiceWorker[] workers = {worker("worker-1"), worker("worker-2"), worker("worker-3")};

        run(workers);
        awaitQueueEmpty();

        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(20);
        assertThat(emailsSent()).as("e-mails sent").isEqualTo(20);
        assertThat(runs(Outcome.CRASHED)).as("runs that crashed").isEqualTo(3);
        int deleted = 0;
        for (InvoiceWorker worker : workers) {
            deleted += worker.stats().deleted();
        }
        assertThat(deleted).as("messages deleted").isEqualTo(20);
    }

    @Test
    @DisplayName("Delete after success: a job that crashes every time is never deleted; it keeps coming back (3 attempts and counting)")
    void aPoisonMessageKeepsComingBack() {
        renderer.crashAlways("INV-0001");
        send("INV-0001");
        InvoiceWorker worker = worker("worker-1");

        run(worker);
        await().atMost(Duration.ofSeconds(20)).until(() ->
                renderer.arrivals("INV-0001") >= 3 || (queueStats().isEmpty() && runningJobs() == 0));

        assertThat(renderer.arrivals("INV-0001")).as("attempts at INV-0001").isGreaterThanOrEqualTo(3);
        assertThat(worker.stats().deleted()).as("messages deleted").isZero();
        assertThat(emailsSent()).as("e-mails sent").isZero();
    }
}
