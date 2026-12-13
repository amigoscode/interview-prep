package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.kafkadelivery.exactlyonce.CreditForwarder;
import com.amigoscode.kafkadelivery.exactlyonce.TopicReader;
import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import com.amigoscode.kafkadelivery.wallet.SimulatedCrash;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Kafka transactions, with CreditForwarder: read 20 payments, write 20 WalletCredited records and
 * commit the offsets in one Kafka transaction. The first instance crashes after 8 records, with its
 * transaction open. A new instance with the same transactional.id takes over and does it again.
 * These checks pass from the start: they document what Kafka's exactly-once covers, and what not.
 */
@Tag("task6")
class KafkaTransactionsIT extends IntegrationTest {

    private static final int PAYMENTS = 20;
    private static final int CRASH_AFTER = 8;

    private String input;
    private String output;
    private List<PaymentReceived> payments;

    @BeforeEach
    void crashAndTakeOver() throws Exception {
        String run = UUID.randomUUID().toString().substring(0, 6);
        input = "eos-payments-" + run;
        output = "eos-credits-" + run;
        createTopic(input, 1);
        createTopic(output, 1);
        payments = newPayments("t6", PAYMENTS);
        for (PaymentReceived payment : payments) {
            kafka.send(input, payment.walletId(), payment.toValue()).get(30, TimeUnit.SECONDS);
        }
        String group = "forwarder-" + run;
        String transactionalId = "forwarder-" + run;

        CreditForwarder first = new CreditForwarder(KAFKA.getBootstrapServers(), input, output, group, transactionalId, jdbc);
        assertThatThrownBy(() -> {
            while (true) {
                first.pollOnce(Duration.ofMillis(500), CRASH_AFTER);
            }
        }).isInstanceOf(SimulatedCrash.class);
        first.crash();

        try (CreditForwarder second = new CreditForwarder(KAFKA.getBootstrapServers(), input, output, group, transactionalId, jdbc)) {
            int forwarded = 0;
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (forwarded < PAYMENTS && System.nanoTime() < deadline) {
                forwarded += second.pollOnce(Duration.ofMillis(500), 0);
            }
        }
    }

    @Test
    @DisplayName("Kafka transactions: a read_committed consumer of the output sees every credit exactly once, although the first try crashed half way")
    void readCommittedSeesEachOnce() {
        List<String> seen = TopicReader.values(KAFKA.getBootstrapServers(), output, "read_committed");

        assertThat(seen).as("WalletCredited records visible with isolation.level=read_committed").hasSize(PAYMENTS).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("Kafka transactions: a read_uncommitted consumer (the default) also sees the 8 records of the aborted transaction")
    void readUncommittedSeesTheAbortedRecords() {
        List<String> seen = TopicReader.values(KAFKA.getBootstrapServers(), output, "read_uncommitted");

        assertThat(seen).as("WalletCredited records visible with isolation.level=read_uncommitted").hasSize(PAYMENTS + CRASH_AFTER);
    }

    @Test
    @DisplayName("Kafka transactions: the database writes of the aborted transaction stay, so 8 payments are credited twice in Postgres")
    void theDatabaseIsNotPartOfIt() {
        assertThat(statementLines(payments)).as("statement lines in Postgres for " + PAYMENTS + " payments").isEqualTo(PAYMENTS + CRASH_AFTER);
        assertThat(balances(payments)).as("balance per wallet, in cents").isNotEqualTo(expectedBalances(payments));
    }
}
