package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.support.IntegrationTest;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import com.amigoscode.sqsvisibility.worker.WorkerSettings;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 4. The queue's visibility timeout is 2 seconds, and these jobs take longer than that. The
 * tests count what happened; they never measure how long anything took.
 */
@Tag("task4")
class VisibilityHeartbeatIT extends IntegrationTest {

    @Test
    @DisplayName("Heartbeat: while a job outlives the visibility timeout, its message stays in flight and no second worker receives it")
    void aSlowJobIsNotReceivedTwice() {
        renderer.holdUntilReleased();
        send("INV-0001");
        run(worker("worker-1"));
        await().atMost(Duration.ofSeconds(10)).until(() -> renderer.arrivals("INV-0001") == 1);

        assertThat(queueStats().notVisible()).as("ApproximateNumberOfMessagesNotVisible while the job runs").isEqualTo(1);

        InvoiceWorker second = worker("worker-2");
        run(second);
        // Each empty receive of worker-2 waits 1 second, so 4 of them outlast the 2 second visibility timeout.
        await().atMost(Duration.ofSeconds(20)).until(() ->
                renderer.arrivals("INV-0001") > 1 || second.stats().emptyReceives() >= 4);
        assertThat(renderer.arrivals("INV-0001")).as("times INV-0001 was started while the first run was still going").isEqualTo(1);

        renderer.release();
        awaitQueueEmpty();
        assertThat(emailsSent()).as("e-mails sent").isEqualTo(1);
    }

    @Test
    @DisplayName("Heartbeat: the worker calls ChangeMessageVisibility while the job runs, and stops once the job is done")
    void theWorkerExtendsTheVisibilityWhileItWorks() {
        renderer.holdUntilReleased();
        send("INV-0001");
        InvoiceWorker worker = worker("worker-1");
        run(worker);
        await().atMost(Duration.ofSeconds(10)).until(() -> renderer.arrivals("INV-0001") == 1);

        // Stop waiting when it has extended 3 times, or when the message is visible again or gone.
        await().atMost(Duration.ofSeconds(20)).until(() -> calls.count("ChangeMessageVisibility") >= 3
                || queueStats().visible() == 1 || queueStats().isEmpty());
        assertThat(calls.count("ChangeMessageVisibility")).as("ChangeMessageVisibility calls while the job runs")
                .isGreaterThanOrEqualTo(3);

        renderer.release();
        awaitQueueEmpty();
        int extensionsWhenDone = calls.count("ChangeMessageVisibility");
        int receivesWhenDone = worker.stats().receiveCalls();
        // Two more 1 second receives on the empty queue: longer than the time between two extensions.
        await().atMost(Duration.ofSeconds(20)).until(() -> worker.stats().receiveCalls() >= receivesWhenDone + 2);
        assertThat(calls.count("ChangeMessageVisibility")).as("ChangeMessageVisibility calls after the job was done")
                .isEqualTo(extensionsWhenDone);
    }

    @Test
    @DisplayName("Heartbeat: a job that crashes still comes back after the visibility timeout and is retried")
    void aCrashedJobStillComesBack() {
        renderer.crashOnFirstAttempt("INV-0001");
        send("INV-0001");

        run(worker("worker-1"));
        awaitQueueEmpty();

        assertThat(emailsSent("INV-0001")).as("e-mails sent for INV-0001").isEqualTo(1);
        assertThat(receiveCountWhenSent("INV-0001")).as("receive count of the run that sent it").isEqualTo(2);
    }

    @Test
    @DisplayName("Heartbeat: 2 workers, 4 jobs that each take longer than the visibility timeout, one crashes once: 4 e-mails, none twice")
    void slowJobsUnderLoadRunOnce() {
        renderer.takes(2500);
        renderer.crashOnFirstAttempt("INV-0002");
        sendJobs(4);
        WorkerSettings oneAtATime = WorkerSettings.defaults().withWaitTimeSeconds(1).withMaxMessages(1);

        run(worker("worker-1", oneAtATime), worker("worker-2", oneAtATime));
        awaitQueueEmpty();

        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(4);
        assertThat(emailsSent()).as("e-mails sent").isEqualTo(4);
        assertThat(runs(Outcome.CRASHED)).as("runs that crashed").isEqualTo(1);
    }
}
