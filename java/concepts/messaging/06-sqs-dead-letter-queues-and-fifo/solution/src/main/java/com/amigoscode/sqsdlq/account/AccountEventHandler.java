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

    /**
     * Handles the event once.
     *
     * <p>Idempotent: SQS delivers every message at least once, and a redrive or a copy re-sent by hand
     * can bring the same event back. The claim and the balance change share one transaction. A failure
     * rolls the claim back, so the retry can do the work; a second delivery after success finds the
     * claim and changes nothing.
     */
    @Transactional
    public Outcome handle(Delivery delivery) {
        long attemptId = attempts.started(delivery);
        AccountEvent event = null;
        try {
            event = EventJson.parse(delivery.body());
            if (!ledger.claim(event.eventId())) {
                attempts.finished(attemptId, event, Outcome.SKIPPED_DUPLICATE, null);
                return Outcome.SKIPPED_DUPLICATE;
            }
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
        // Deposits paid in at a branch carry no reference.
        String reference = event.reference() == null ? "paid in at a branch" : event.reference().strip();
        return (event.type() == EventType.DEPOSIT ? "Deposit: " : "Withdrawal: ") + reference;
    }

    private static String describe(RuntimeException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + ": " + e.getMessage();
    }
}
