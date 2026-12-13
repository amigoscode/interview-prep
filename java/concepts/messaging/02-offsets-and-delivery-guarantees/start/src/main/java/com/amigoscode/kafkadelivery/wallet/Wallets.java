package com.amigoscode.kafkadelivery.wallet;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The wallet balances in Postgres. */
@Service
public class Wallets {

    private final JdbcTemplate jdbc;

    public Wallets(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Credits one payment to its wallet and adds a line to the customer's statement. Returns true
     * when it credited the payment.
     *
     * <p>TODO Task 4: Kafka delivers at least once. Make a redelivered event change nothing (and
     * return false), using a processed_events table.
     */
    @Transactional
    public boolean credit(PaymentReceived payment) {
        // An increment: not idempotent. Run it twice and the customer has the money twice.
        // last_payment_id is set, not added to: that part would be harmless to repeat.
        jdbc.update("""
                insert into wallet (id, balance_cents, last_payment_id) values (?, ?, ?)
                on conflict (id) do update
                   set balance_cents = wallet.balance_cents + excluded.balance_cents,
                       last_payment_id = excluded.last_payment_id
                """, payment.walletId(), payment.amountCents(), payment.eventId());
        jdbc.update("insert into statement_line (wallet_id, event_id, amount_cents) values (?, ?, ?)",
                payment.walletId(), payment.eventId(), payment.amountCents());
        return true;
    }

    /** The balance of one wallet in cents, 0 if it has never been credited. */
    public long balanceCents(String walletId) {
        Long balance = jdbc.query("select balance_cents from wallet where id = ?",
                rs -> rs.next() ? rs.getLong(1) : null, walletId);
        return balance == null ? 0 : balance;
    }

    /** How many statement lines (credits) one wallet has. */
    public int statementLines(String walletId) {
        Integer lines = jdbc.queryForObject("select count(*) from statement_line where wallet_id = ?", Integer.class, walletId);
        return lines == null ? 0 : lines;
    }
}
