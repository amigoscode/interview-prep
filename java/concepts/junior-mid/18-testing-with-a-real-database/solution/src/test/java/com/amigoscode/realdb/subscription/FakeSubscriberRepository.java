package com.amigoscode.realdb.subscription;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * An in-memory stand-in for SubscriberRepository. It does what we BELIEVE the SQL does. It cannot
 * tell us whether the SQL really does it: that is SubscriberRepositoryTest's job, on Postgres.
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
