package com.amigoscode.outbox.outbox;

import com.amigoscode.outbox.fault.CrashSwitch;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates relays wired to the application's database and Kafka producer. */
@Component
public class OutboxRelays {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final CrashSwitch crashes;
    private final int batchSize;

    public OutboxRelays(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, KafkaTemplate<String, String> kafka,
                        CrashSwitch crashes, @Value("${outbox.relay.batch-size}") int batchSize) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.kafka = kafka;
        this.crashes = crashes;
        this.batchSize = batchSize;
    }

    public OutboxRelay create(String name) {
        return create(name, batchSize, RelayHooks.NONE);
    }

    public OutboxRelay create(String name, int batchSize, RelayHooks hooks) {
        return new OutboxRelay(name, jdbc, tx, kafka, crashes, hooks, batchSize);
    }
}
