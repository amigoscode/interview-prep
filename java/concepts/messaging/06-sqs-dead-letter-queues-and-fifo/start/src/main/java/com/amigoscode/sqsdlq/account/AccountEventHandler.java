package com.amigoscode.sqsdlq.account;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles one account event: read the JSON, ask the fraud service, update the balance. Throws when
 * something fails; the worker then leaves the message in the queue, and SQS hands it out again.
 */
@Component
public class AccountEventHandler {

    private final Ledger ledger;
    private final FraudCheck fraudCheck;
    private final Attempts attempts;

    public AccountEventHandler(Ledger ledger, FraudCheck fraudCheck, Attempts attempts) {
        this.ledger = ledger;
        this.fraudCheck = fraudCheck;
        this.attempts = attempts;
    }

    /** Handles the event once. */
    @Transactional
    public Outcome handle(Delivery delivery) {
        long attemptId = attempts.started(delivery);
        AccountEvent event = null;
        try {
            event = EventJson.parse(delivery.body());
            fraudCheck.check(event, delivery.receiveCount());
            Outcome outcome = ledger.apply(event, statementLine(event));
            attempts.finished(attemptId, event, outcome, null);
            return outcome;
        } catch (RuntimeException e) {
            attempts.finished(attemptId, event, Outcome.FAILED, describe(e));
            throw e;
        }
    }

    /** The line the customer sees on the statement, for example "Deposit: salary". */
    static String statementLine(AccountEvent event) {
        String reference = event.reference().strip();
        return (event.type() == EventType.DEPOSIT ? "Deposit: " : "Withdrawal: ") + reference;
    }

    private static String describe(RuntimeException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + ": " + e.getMessage();
    }
}
