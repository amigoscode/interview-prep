package com.amigoscode.sqsvisibility;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.sqsvisibility.support.IntegrationTest;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Nothing crashes and nothing is slow. Passes from the start and must stay green. */
@Tag("baseline")
class HappyPathIT extends IntegrationTest {

    @Test
    @DisplayName("Happy path: 1 worker, 10 jobs, nothing goes wrong: 10 e-mails, one per job, queue empty")
    void oneWorkerSendsEveryJobOnce() {
        sendJobs(10);
        InvoiceWorker worker = worker("worker-1");

        run(worker);
        awaitQueueEmpty();

        assertThat(emailsSent()).as("e-mails sent").isEqualTo(10);
        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(10);
        assertThat(worker.stats().deleted()).as("messages deleted").isEqualTo(10);
    }

    @Test
    @DisplayName("Happy path: 3 workers share 20 jobs: 20 e-mails, one per job, queue empty")
    void threeWorkersShareTheQueue() {
        sendJobs(20);

        run(worker("worker-1"), worker("worker-2"), worker("worker-3"));
        awaitQueueEmpty();

        assertThat(emailsSent()).as("e-mails sent").isEqualTo(20);
        assertThat(jobsDone()).as("jobs that got an e-mail").isEqualTo(20);
    }
}
