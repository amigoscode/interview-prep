package com.amigoscode.equality.db;

import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Writes down every SQL statement Hibernate sends while recording is on, so the demo can print it
 * and the tests can count it. Registered in application.properties. Nothing to change here.
 */
public class SqlRecorder implements StatementInspector {

    private static final List<String> STATEMENTS = new ArrayList<>();
    private static boolean recording;

    public static synchronized void start() {
        STATEMENTS.clear();
        recording = true;
    }

    /** Stops recording and returns what was sent since start(). */
    public static synchronized List<String> stop() {
        recording = false;
        return List.copyOf(STATEMENTS);
    }

    @Override
    public String inspect(String sql) {
        synchronized (SqlRecorder.class) {
            if (recording) {
                STATEMENTS.add(sql);
            }
        }
        return sql;
    }
}
