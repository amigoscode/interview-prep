package com.amigoscode.realdb.subscription;

import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class SubscriptionService {

    public enum Outcome { SUBSCRIBED, ALREADY_SUBSCRIBED }

    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

    private final SubscriberRepository subscribers;

    public SubscriptionService(SubscriberRepository subscribers) {
        this.subscribers = subscribers;
    }

    /** Subscribes an address to the newsletter. Subscribing twice is fine: the second time changes nothing. */
    public Outcome subscribe(String email) {
        String address = email == null ? "" : email.strip();
        if (!EMAIL.matcher(address).matches()) {
            throw new InvalidEmailException(email);
        }
        return subscribers.subscribe(address) == 1 ? Outcome.SUBSCRIBED : Outcome.ALREADY_SUBSCRIBED;
    }
}
