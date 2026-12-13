package com.amigoscode.sqsvisibility.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.sqs.JobQueue;
import com.amigoscode.sqsvisibility.sqs.QueueStats;
import com.amigoscode.sqsvisibility.sqs.Queues;
import com.amigoscode.sqsvisibility.sqs.SqsCallCounter;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import com.amigoscode.sqsvisibility.worker.WorkerFactory;
import com.amigoscode.sqsvisibility.worker.WorkerGroup;
import com.amigoscode.sqsvisibility.worker.WorkerSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * Base class for the *IT tests. They run the real workers against a real ElasticMQ and a real
 * Postgres. Every test gets its own new queue with a 2 second visibility timeout, and a renderer
 * it controls.
 */
@SpringBootTest(properties = {"spring.main.banner-mode=off", "jobs.render-millis=0"})
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    /** Seconds. Short, so a test that waits for a message to come back does not wait long. */
    protected static final int VISIBILITY_TIMEOUT = 2;

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        Containers.sqs(registry);
        Containers.database(registry);
    }

    @TestConfiguration
    public static class TestBeans {

        @Bean
        @Primary
        ControllableRenderer controllableRenderer() {
            return new ControllableRenderer();
        }
    }

    @Autowired
    protected SqsClient sqs;

    @Autowired
    protected Queues queues;

    @Autowired
    protected SqsCallCounter calls;

    @Autowired
    protected ControllableRenderer renderer;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private WorkerFactory workerFactory;

    protected JobQueue queue;

    private final List<WorkerGroup> groups = new ArrayList<>();

    @BeforeEach
    void freshQueue() {
        renderer.reset();
        jdbc.execute("truncate table job_run, processed_job");
        queue = queues.create("test-" + UUID.randomUUID(), VISIBILITY_TIMEOUT);
        calls.reset();
    }

    @AfterEach
    void stopWorkers() {
        renderer.release();
        groups.forEach(WorkerGroup::close);
        groups.clear();
    }

    /** Sends jobs INV-0001 to INV-{count} and returns their ids. */
    protected List<String> sendJobs(int count) {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            String id = String.format("INV-%04d", i);
            queues.send(queue, id);
            ids.add(id);
        }
        return ids;
    }

    protected void send(String jobId) {
        queues.send(queue, jobId);
    }

    /**
     * A worker with the project's settings, except that a receive on an empty queue waits 1 second
     * instead of up to 20, so the tests finish quickly. Task 7 tests the real settings.
     */
    protected InvoiceWorker worker(String name) {
        return worker(name, WorkerSettings.defaults().withWaitTimeSeconds(1));
    }

    protected InvoiceWorker worker(String name, WorkerSettings settings) {
        return workerFactory.create(name, queue, settings);
    }

    /** Starts the workers, each polling in a loop on its own thread. They stop after the test. */
    protected WorkerGroup run(InvoiceWorker... workers) {
        WorkerGroup group = WorkerGroup.start(List.of(workers));
        groups.add(group);
        return group;
    }

    protected QueueStats queueStats() {
        return queues.stats(queue);
    }

    /** E-mails that reached a customer: job runs that ended SENT. */
    protected int emailsSent() {
        return runs(Outcome.SENT);
    }

    protected int emailsSent(String jobId) {
        return jdbc.queryForObject("select count(*) from job_run where outcome = 'SENT' and job_id = ?", Integer.class, jobId);
    }

    protected int runs(Outcome outcome) {
        return jdbc.queryForObject("select count(*) from job_run where outcome = ?", Integer.class, outcome.name());
    }

    /** Distinct jobs that got at least one e-mail. */
    protected int jobsDone() {
        return jdbc.queryForObject("select count(distinct job_id) from job_run where outcome = 'SENT'", Integer.class);
    }

    /** The receive count of the run that sent this job's e-mail. */
    protected int receiveCountWhenSent(String jobId) {
        return jdbc.queryForObject("select max(receive_count) from job_run where outcome = 'SENT' and job_id = ?",
                Integer.class, jobId);
    }

    protected int runningJobs() {
        return jdbc.queryForObject("select count(*) from job_run where outcome is null", Integer.class);
    }

    protected void awaitEmails(int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> emailsSent() >= count);
    }

    /** Waits until every message has been deleted and no job is running. */
    protected void awaitQueueEmpty() {
        await().atMost(Duration.ofSeconds(30)).until(() -> queueStats().isEmpty() && runningJobs() == 0);
    }

    /** One ReceiveMessage straight from the test, asking for the receive count. */
    protected List<Message> receiveDirectly(int waitSeconds) {
        return sqs.receiveMessage(b -> b
                .queueUrl(queue.url())
                .maxNumberOfMessages(10)
                .waitTimeSeconds(waitSeconds)
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)).messages();
    }

    protected static int receiveCount(Message message) {
        return Integer.parseInt(message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
    }
}
