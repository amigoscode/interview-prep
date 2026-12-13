package com.amigoscode.sqsdlq.account;

/** Asks the fraud service about an event before it touches the balance. Throws if the service cannot answer. */
public interface FraudCheck {

    void check(AccountEvent event, int receiveCount);
}
