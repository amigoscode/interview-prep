package com.amigoscode.sqsdlq.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.Outcome;
import com.amigoscode.sqsdlq.sqs.DeadLetterAlarm;
import com.amigoscode.sqsdlq.sqs.DeadLetters;
import com.amigoscode.sqsdlq.sqs.EventPublisher;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.sqs.QueueStats;
import com.amigoscode.sqsdlq.sqs.QueueType;
import com.amigoscode.sqsdlq.sqs.Queues;
import com.amigoscode.sqsdlq.worker.EventWorker;
import com.amigoscode.sqsdlq.worker.WorkerFactory;
import com.amigoscode.sqsdlq.worker.WorkerGroup;
import com.amigoscode.sqsdlq.worker.WorkerSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Base class for the *IT tests. They run the real workers against a real ElasticMQ and a real
 * Postgres. Every test makes its own new queues, with a 1 second visibility timeout unless it says
 * otherwise, and controls the fraud check.
 */
@SpringBootTest(properties = "spring.main.banner-mode=off")
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    /** Seconds. Short, so a test that waits for a message to come back does not wait long. */
    protected static final int VISIBILITY_TIMEOUT = 1;

    /** Long enough that a message held on purpose in a worker's hands does not come back meanwhile. */
    protected static final int LONG_VISIBILITY_TIMEOUT = 10;

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        Containers.sqs(registry);
        Containers.database(registry);
    }

    @TestConfiguration
    public static class TestBeans {

        @Bean
        @Primary
        ControllableFraudCheck controllableFraudCheck() {
            return new ControllableFraudCheck();
        }
    }

    @Autowired
    protected SqsClient sqs;

    @Autowired
    protected Queues queues;

    @Autowired
    protected EventPublisher publisher;

    @Autowired
    protected DeadLetters deadLetters;

    @Autowired
    protected DeadLetterAlarm alarm;

    @Autowired
    protected ControllableFraudCheck fraud;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private WorkerFactory workerFactory;

    private final List<WorkerGroup> groups = new ArrayList<>();

    @BeforeEach
    void cleanSlate() {
        fraud.reset();
        jdbc.execute("truncate table account, ledger_entry, event_attempt, processed_event");
    }

    @AfterEach
    void stopWorkers() {
        fraud.release();
        groups.forEach(WorkerGroup::close);
        groups.clear();
    }

    // ---- queues ----

    /** A standard queue and its dead-letter queue, made by the project's Queues.create. */
    protected EventQueue standardQueue() {
        return standardQueue(VISIBILITY_TIMEOUT);
    }

    protected EventQueue standardQueue(int visibilityTimeoutSeconds) {
        return queues.create("test-" + UUID.randomUUID(), QueueType.STANDARD, visibilityTimeoutSeconds);
    }

    /** A FIFO queue and its dead-letter queue, made by the project's Queues.create. */
    protected EventQueue fifoQueue() {
        return fifoQueue(VISIBILITY_TIMEOUT);
    }

    protected EventQueue fifoQueue(int visibilityTimeoutSeconds) {
        return queues.create("test-" + UUID.randomUUID(), QueueType.FIFO, visibilityTimeoutSeconds);
    }

    /** Creates a queue straight through the SDK, with these attributes, and returns its URL. */
    protected String createQueueDirectly(String name, Map<QueueAttributeName, String> attributes) {
        return sqs.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
    }

    protected String arnOf(String url) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
    }

    protected QueueStats stats(String url) {
        return queues.stats(url);
    }

    // ---- workers ----

    /**
     * A worker with the project's settings for this queue, except that a receive on an empty queue
     * waits 1 second instead of up to 20, so the tests finish quickly.
     */
    protected EventWorker worker(String name, EventQueue queue) {
        return worker(name, queue, WorkerSettings.forQueue(queue).withWaitTimeSeconds(1));
    }

    protected EventWorker worker(String name, EventQueue queue, WorkerSettings settings) {
        return workerFactory.create(name, queue, settings);
    }

    /** Starts the workers, each polling in a loop on its own thread. They stop after the test. */
    protected WorkerGroup run(EventWorker... workers) {
        WorkerGroup group = WorkerGroup.start(List.of(workers));
        groups.add(group);
        return group;
    }

    // ---- events ----

    protected String publish(EventQueue queue, AccountEvent event) {
        return publisher.publish(queue, event);
    }

    /** A message whose body was cut off half way: not valid JSON. It fails on every receive. */
    protected String publishMalformed(EventQueue queue, String eventId, String accountId) {
        return publisher.publishRaw(queue, malformedBody(eventId, accountId), accountId, eventId);
    }

    protected static String malformedBody(String eventId, String accountId) {
        return "{\"eventId\":\"" + eventId + "\",\"accountId\":\"" + accountId + "\",\"type\":\"DEPOSIT\",\"amou";
    }

    protected static String eventId(int n) {
        return String.format("EVT-%04d", n);
    }

    protected static String account(int n) {
        return String.format("ACC-%02d", n);
    }

    // ---- what happened ----

    protected long balance(String accountId) {
        List<Long> balances = jdbc.queryForList("select balance from account where id = ?", Long.class, accountId);
        return balances.isEmpty() ? 0 : balances.getFirst();
    }

    /** How many times any worker started on the message with this event id. */
    protected int attempts(String eventId) {
        return jdbc.queryForObject("select count(*) from event_attempt where label = ?", Integer.class, eventId);
    }

    protected int attempts(String eventId, Outcome outcome) {
        return jdbc.queryForObject("select count(*) from event_attempt where label = ? and outcome = ?",
                Integer.class, eventId, outcome.name());
    }

    /** Events that changed a balance (applied, not declined). */
    protected int applied() {
        return jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'APPLIED'", Integer.class);
    }

    protected int applied(String eventId) {
        return jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'APPLIED' and event_id = ?",
                Integer.class, eventId);
    }

    /** The account's ledger entries in the order they were written, for example ["WITHDRAW DECLINED", "DEPOSIT APPLIED"]. */
    protected List<String> history(String accountId) {
        return jdbc.queryForList("select type || ' ' || outcome from ledger_entry where account_id = ? order by id",
                String.class, accountId);
    }

    protected int runningAttempts() {
        return jdbc.queryForObject("select count(*) from event_attempt where outcome is null", Integer.class);
    }

    /** Waits until the source queue holds nothing at all and no worker is busy. */
    protected void awaitQuiet(EventQueue queue) {
        await().atMost(PATIENCE).until(() -> stats(queue.url()).isEmpty() && runningAttempts() == 0);
    }

    /** Waits for a condition, at most 30 seconds. */
    protected void awaitUntil(java.util.concurrent.Callable<Boolean> condition) {
        await().atMost(PATIENCE).until(condition);
    }

    // ---- straight to SQS ----

    /** One ReceiveMessage straight from the test, asking for every system attribute. */
    protected List<Message> receiveDirectly(String url, int maxMessages, int waitSeconds) {
        return sqs.receiveMessage(b -> b
                .queueUrl(url)
                .maxNumberOfMessages(maxMessages)
                .waitTimeSeconds(waitSeconds)
                .messageSystemAttributeNames(MessageSystemAttributeName.ALL)).messages();
    }

    protected static int receiveCount(Message message) {
        return Integer.parseInt(message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
    }
}
