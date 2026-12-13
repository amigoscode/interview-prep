package com.amigoscode.realdb.subscription;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * An in-memory stand-in for SubscriberRepository. Its query uses ON CONFLICT, which H2 cannot run,
 * so the service is tested with this instead.
 */
class FakeSubscriberRepository implements SubscriberRepository {

    private final Set<String> addresses = new HashSet<>();

    @Override
    public int subscribe(String email) {
        return addresses.add(email.toLowerCase(Locale.ROOT)) ? 1 : 0;
    }

    @Override
    public long count() {
        return addresses.size();
    }
}
