package com.amigoscode.outbox.support;

import com.amigoscode.outbox.outbox.OutboxMessage;
import com.amigoscode.outbox.outbox.RelayHooks;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Remembers every row a relay read, and does nothing else. */
public class RecordingHooks implements RelayHooks {

    private final List<OutboxMessage> rows = new CopyOnWriteArrayList<>();

    @Override
    public void claimed(String relay, List<OutboxMessage> batch) {
        rows.addAll(batch);
    }

    public List<OutboxMessage> rows() {
        return List.copyOf(rows);
    }
}
