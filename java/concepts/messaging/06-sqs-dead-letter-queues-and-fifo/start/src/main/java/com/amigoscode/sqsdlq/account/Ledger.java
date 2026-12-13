package com.amigoscode.sqsdlq.account;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The account balances and the ledger entries. Call it inside a transaction. */
@Component
public class Ledger {

    private final JdbcTemplate jdbc;

    public Ledger(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Applies a deposit, or a withdrawal if the balance covers it. Writes one ledger entry either way. */
    public Outcome apply(AccountEvent event, String description) {
        jdbc.update("insert into account (id, balance) values (?, 0) on conflict (id) do nothing", event.accountId());
        long balance = jdbc.queryForObject("select balance from account where id = ? for update", Long.class, event.accountId());
        Outcome outcome;
        long after;
        if (event.type() == EventType.DEPOSIT) {
            outcome = Outcome.APPLIED;
            after = balance + event.amount();
        } else if (balance >= event.amount()) {
            outcome = Outcome.APPLIED;
            after = balance - event.amount();
        } else {
            outcome = Outcome.DECLINED;
            after = balance;
        }
        jdbc.update("update account set balance = ? where id = ?", after, event.accountId());
        jdbc.update("""
                insert into ledger_entry (event_id, account_id, type, amount, outcome, balance_after, description)
                values (?, ?, ?, ?, ?, ?, ?)
                """, event.eventId(), event.accountId(), event.type().name(), event.amount(), outcome.name(), after, description);
        return outcome;
    }

    /** The account's balance, 0 if the account has never been used. */
    public long balance(String accountId) {
        List<Long> balances = jdbc.queryForList("select balance from account where id = ?", Long.class, accountId);
        return balances.isEmpty() ? 0 : balances.getFirst();
    }
}
