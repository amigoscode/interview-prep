package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** The real WalletListener and Wallets, crashed and restarted: every payment must take effect exactly once. */
@Tag("task4")
class IdempotentConsumerIT extends IntegrationTest {

    private static final int PAYMENTS = 100;
    private static final int CRASH_AFTER = 30;

    @Test
    @DisplayName("Idempotent: after a crash and a replay, every wallet holds exactly what was paid in, with one statement line per payment")
    void exactlyOnceEffect() {
        CrashRun run = crashAndRestart(newPayments("t4a", PAYMENTS), CRASH_AFTER);

        assertThat(balances(run.payments())).as("balance per wallet, in cents").isEqualTo(expectedBalances(run.payments()));
        assertThat(statementLines(run.payments())).as("statement lines for " + PAYMENTS + " payments").isEqualTo(PAYMENTS);
    }

    @Test
    @DisplayName("Idempotent: processed_events holds exactly one row per payment, keyed by its event id")
    void oneProcessedEventPerPayment() {
        CrashRun run = crashAndRestart(newPayments("t4b", PAYMENTS), CRASH_AFTER);

        List<String> ids = run.payments().stream().map(PaymentReceived::eventId).toList();
        Integer rows = processedEventsQuery("select count(*) from processed_events where event_id = any (?)", ids);
        assertThat(rows).as("rows in processed_events for these " + PAYMENTS + " event ids").isEqualTo(PAYMENTS);
    }

    @Test
    @DisplayName("Idempotent: the same event sent twice by the payments service (two offsets, one event id) is credited once")
    void sameEventAtTwoOffsets() {
        List<PaymentReceived> payments = newPayments("t4c", 10);
        PaymentReceived resent = payments.getFirst();
        List<Placement> placements = new ArrayList<>(publishAll(List.of(resent)));
        placements.addAll(publishAll(payments));   // the first one again, at a new offset
        start(walletConsumer());

        awaitSettled(payments);

        assertThat(placements.get(0).offset()).as("offsets of the two copies")
                .isNotEqualTo(placements.get(1).offset());
        assertThat(crashes.deliveriesOf(resent.eventId())).as("times the event was handed to the listener").isEqualTo(2);
        assertThat(balances(payments)).as("balance per wallet, in cents").isEqualTo(expectedBalances(payments));
        assertThat(statementLines(payments)).as("statement lines for 10 distinct events, one of them sent twice").isEqualTo(10);
    }

    @Test
    @DisplayName("Idempotent: the processed_events row and the balance update are written in one database transaction")
    void oneTransaction() {
        PaymentReceived payment = newPayments("t4d", 1).getFirst();
        try {
            jdbc.execute("create table if not exists tx_probe (what text, row_key text, txid bigint)");
            jdbc.execute("""
                    create or replace function tx_probe_row() returns trigger language plpgsql as $$
                    begin
                        insert into tx_probe values (tg_argv[0], to_jsonb(new) ->> tg_argv[1], txid_current());
                        return new;
                    end $$""");
            jdbc.execute("drop trigger if exists tx_probe_wallet on wallet");
            jdbc.execute("create trigger tx_probe_wallet after insert or update on wallet for each row execute function tx_probe_row('wallet', 'id')");
            try {
                jdbc.execute("drop trigger if exists tx_probe_processed on processed_events");
                jdbc.execute("create trigger tx_probe_processed after insert on processed_events for each row execute function tx_probe_row('processed_events', 'event_id')");
            } catch (DataAccessException e) {
                fail("There is no processed_events table yet (" + e.getMostSpecificCause().getMessage().lines().findFirst().orElse("") + ")");
            }

            wallets.credit(payment);

            List<Long> walletTx = jdbc.queryForList("select txid from tx_probe where what = 'wallet' and row_key = ?", Long.class, payment.walletId());
            List<Long> processedTx = jdbc.queryForList("select txid from tx_probe where what = 'processed_events' and row_key = ?", Long.class, payment.eventId());
            assertThat(walletTx).as("transactions that changed the wallet").hasSize(1);
            assertThat(processedTx).as("transactions that inserted into processed_events").hasSize(1);
            assertThat(processedTx.getFirst()).as("transaction id of the processed_events insert, compared with the wallet update")
                    .isEqualTo(walletTx.getFirst());
        } finally {
            jdbc.execute("drop trigger if exists tx_probe_wallet on wallet");
            try {
                jdbc.execute("drop trigger if exists tx_probe_processed on processed_events");
            } catch (DataAccessException ignored) {
                // no processed_events table
            }
        }
    }

    private Integer processedEventsQuery(String sql, List<String> ids) {
        try {
            return jdbc.queryForObject(sql, Integer.class, (Object) ids.toArray(String[]::new));
        } catch (DataAccessException e) {
            fail("Cannot read processed_events (" + e.getMostSpecificCause().getMessage().lines().findFirst().orElse("") + ")");
            return null;
        }
    }
}
