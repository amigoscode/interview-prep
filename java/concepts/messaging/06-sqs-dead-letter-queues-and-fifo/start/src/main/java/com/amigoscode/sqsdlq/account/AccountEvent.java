package com.amigoscode.sqsdlq.account;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One event for one account, as it travels in the body of an SQS message:
 * {"eventId":"EVT-0007","accountId":"ACC-02","type":"DEPOSIT","amount":100,"reference":"salary"}
 *
 * @param eventId   unique per event. A producer that sends the same event twice sends the same id
 * @param accountId the account it belongs to
 * @param type      DEPOSIT or WITHDRAW
 * @param amount    in whole pounds, more than zero
 * @param reference what the customer sees on the statement. Deposits made in a branch have none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AccountEvent(String eventId, String accountId, EventType type, long amount, String reference) {

    public static AccountEvent deposit(String eventId, String accountId, long amount) {
        return new AccountEvent(eventId, accountId, EventType.DEPOSIT, amount, "transfer");
    }

    /** A cash deposit paid in at a branch: the event has no reference. */
    public static AccountEvent branchDeposit(String eventId, String accountId, long amount) {
        return new AccountEvent(eventId, accountId, EventType.DEPOSIT, amount, null);
    }

    public static AccountEvent withdraw(String eventId, String accountId, long amount) {
        return new AccountEvent(eventId, accountId, EventType.WITHDRAW, amount, "card payment");
    }
}
