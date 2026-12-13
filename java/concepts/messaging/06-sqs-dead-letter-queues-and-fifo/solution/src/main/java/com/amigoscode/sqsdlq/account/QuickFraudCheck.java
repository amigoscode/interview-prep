package com.amigoscode.sqsdlq.account;

import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The fraud check the application uses: it says yes at once. ./demo tells it which events time out on
 * their first attempt. The tests replace it with a fraud check they control exactly.
 */
@Component
public class QuickFraudCheck implements FraudCheck {

    private volatile Set<String> timeOutOnFirstAttempt = Set.of();

    /** These events time out the first time they are checked (receive count 1), and pass after that. */
    public void timeOutOnFirstAttempt(Set<String> eventIds) {
        this.timeOutOnFirstAttempt = Set.copyOf(eventIds);
    }

    @Override
    public void check(AccountEvent event, int receiveCount) {
        if (receiveCount == 1 && timeOutOnFirstAttempt.contains(event.eventId())) {
            throw new FraudCheckUnavailableException("fraud check timed out for " + event.eventId());
        }
    }
}
