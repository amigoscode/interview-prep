package com.amigoscode.outbox.outbox;

import java.util.List;

/**
 * A seam in the relay, for the tests: they use it to stop a relay right after it has picked its
 * batch, so they can line up two relays exactly the way a race lines them up. In the application
 * it does nothing.
 */
public interface RelayHooks {

    RelayHooks NONE = (relay, batch) -> {
    };

    /** Called after the relay has read its batch, before it publishes anything. */
    void claimed(String relay, List<OutboxMessage> batch);
}
