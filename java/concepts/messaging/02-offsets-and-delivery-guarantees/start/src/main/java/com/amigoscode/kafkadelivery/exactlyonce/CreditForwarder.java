package com.amigoscode.kafkadelivery.exactlyonce;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.wallet.SimulatedCrash;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Kafka's "exactly once": read, process, write, inside one Kafka transaction. Reads PaymentReceived
 * from the payments topic, writes a WalletCredited record for each to the wallet-credits topic, and
 * commits the consumer offsets as part of the same transaction. Either the output records and the
 * offsets are committed together, or neither is.
 *
 * <p>It also credits the wallet in Postgres, with a plain increment, on purpose. That write is not
 * part of the Kafka transaction and nothing can make it part of it: Postgres commits on its own.
 * ./demo --scenario kafka-transactions and Task 6 show what that means after a crash.
 *
 * <p>Plain Kafka client code, so every step is visible. Spring Kafka does the same for a listener
 * when you set {@code spring.kafka.producer.transaction-id-prefix}.
 */
public final class CreditForwarder implements AutoCloseable {

    public static final String OUTPUT_TOPIC = "wallet-credits";

    private final KafkaConsumer<String, String> consumer;
    private final KafkaProducer<String, String> producer;
    private final JdbcTemplate jdbc;
    private final String outputTopic;

    /**
     * @param transactionalId the same for every instance that replaces this one. When a new instance
     *                        calls initTransactions() with it, Kafka aborts whatever the old one left
     *                        open and fences the old one off ("zombie fencing").
     */
    public CreditForwarder(String bootstrap, String inputTopic, String outputTopic, String group, String transactionalId,
                           JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.outputTopic = outputTopic;
        Map<String, Object> consumerConfig = new HashMap<>();
        consumerConfig.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        consumerConfig.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        consumerConfig.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);           // offsets go into the transaction
        consumerConfig.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");   // skip aborted input, if any
        consumerConfig.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumerConfig.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerConfig.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        this.consumer = new KafkaConsumer<>(consumerConfig);

        Map<String, Object> producerConfig = new HashMap<>();
        producerConfig.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        producerConfig.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, transactionalId);    // implies enable.idempotence=true
        producerConfig.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        producerConfig.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        this.producer = new KafkaProducer<>(producerConfig);

        producer.initTransactions();
        consumer.subscribe(List.of(inputTopic));
    }

    /**
     * Polls once and handles what it got in one Kafka transaction. Returns how many records it
     * forwarded and committed.
     *
     * @param crashAfter if greater than 0, "crash" after handling this many records of the batch:
     *                   the records are sent, but neither the transaction nor the offsets are committed.
     */
    public int pollOnce(Duration timeout, int crashAfter) {
        ConsumerRecords<String, String> records = consumer.poll(timeout);
        if (records.isEmpty()) {
            return 0;
        }
        producer.beginTransaction();
        int handled = 0;
        for (ConsumerRecord<String, String> record : records) {
            PaymentReceived payment = PaymentReceived.parse(record.value());
            creditWithoutDedup(payment);
            producer.send(new ProducerRecord<>(outputTopic, payment.walletId(), "WalletCredited:" + payment.toValue()));
            handled++;
            if (handled == crashAfter) {
                producer.flush();   // the records reach the broker, inside the open transaction...
                throw new SimulatedCrash("Simulated crash in the middle of a Kafka transaction");   // ...and the process dies
            }
        }
        Map<TopicPartition, OffsetAndMetadata> next = new HashMap<>();
        for (TopicPartition partition : records.partitions()) {
            List<ConsumerRecord<String, String>> inPartition = records.records(partition);
            next.put(partition, new OffsetAndMetadata(inPartition.getLast().offset() + 1));
        }
        producer.sendOffsetsToTransaction(next, consumer.groupMetadata());
        producer.commitTransaction();
        return handled;
    }

    /** A plain increment and a statement line, in Postgres's own transaction. Not idempotent, on purpose. */
    private void creditWithoutDedup(PaymentReceived payment) {
        jdbc.update("""
                insert into wallet (id, balance_cents, last_payment_id) values (?, ?, ?)
                on conflict (id) do update
                   set balance_cents = wallet.balance_cents + excluded.balance_cents,
                       last_payment_id = excluded.last_payment_id
                """, payment.walletId(), payment.amountCents(), payment.eventId());
        jdbc.update("insert into statement_line (wallet_id, event_id, amount_cents) values (?, ?, ?)",
                payment.walletId(), payment.eventId(), payment.amountCents());
    }

    /** Closes like a process that dies: no commit, no abort. The open transaction stays open on the broker. */
    public void crash() {
        producer.close(Duration.ZERO);
        consumer.close(org.apache.kafka.clients.consumer.CloseOptions.timeout(Duration.ZERO));
    }

    @Override
    public void close() {
        producer.close();
        consumer.close();
    }
}
