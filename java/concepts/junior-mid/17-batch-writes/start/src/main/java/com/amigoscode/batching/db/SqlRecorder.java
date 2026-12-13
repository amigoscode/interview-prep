package com.amigoscode.batching.db;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyIn;
import org.postgresql.copy.CopyManager;
import org.postgresql.core.BaseConnection;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Records every round trip the application makes to Postgres, whoever makes it: Hibernate, Spring
 * Data, JdbcTemplate or a COPY. ./demo and the tests use it to answer "how many times did this
 * import talk to the database, and how many rows did each trip carry?"
 *
 *     SqlRecorder.start();
 *     ... run the import ...
 *     Recording recording = SqlRecorder.stop();
 *
 * It wraps the DataSource, so it sees exactly what reaches the JDBC driver: one execute() is one
 * round trip, one executeBatch() is one round trip however many rows were added to the batch.
 * (Hibernate's own statement counters count a batch differently, which is why they are not used.)
 *
 * <p>A teaching tool: do not ship a static, shared recorder like this in a real application.
 */
public final class SqlRecorder {

    private static final Object LOCK = new Object();
    private static final Set<String> EXECUTE = Set.of("execute", "executeQuery", "executeUpdate", "executeLargeUpdate");
    private static final Set<String> EXECUTE_BATCH = Set.of("executeBatch", "executeLargeBatch");

    private static List<SqlCall> calls;
    private static int commits;
    private static int rollbacks;

    public static void start() {
        synchronized (LOCK) {
            calls = new ArrayList<>();
            commits = 0;
            rollbacks = 0;
        }
    }

    /** Stops recording and returns what was sent since start(). */
    public static Recording stop() {
        synchronized (LOCK) {
            Recording recording = new Recording(calls == null ? List.of() : List.copyOf(calls), commits, rollbacks);
            calls = null;
            return recording;
        }
    }

    private static void record(String sql, SqlCall.Kind kind, int rows) {
        synchronized (LOCK) {
            if (calls != null) {
                calls.add(new SqlCall(sql, kind, rows));
            }
        }
    }

    private static void recordEnd(boolean commit) {
        synchronized (LOCK) {
            if (calls != null) {
                if (commit) {
                    commits++;
                } else {
                    rollbacks++;
                }
            }
        }
    }

    /** Wraps every DataSource bean of the application. */
    @Configuration
    static class Wiring {

        @Bean
        static BeanPostProcessor recordSqlOfEveryDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof DataSource dataSource && !(bean instanceof RecordingDataSource)
                            ? new RecordingDataSource(dataSource) : bean;
                }
            };
        }
    }

    private static final class RecordingDataSource extends DelegatingDataSource {

        RecordingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return watch(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return watch(super.getConnection(username, password));
        }

        private static Connection watch(Connection connection) {
            return proxy(Connection.class, (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("unwrap") && args[0] == PGConnection.class) {
                    return watchCopy(connection.unwrap(PGConnection.class));
                }
                Object result = call(connection, method, args);
                if (name.equals("commit")) {
                    recordEnd(true);
                } else if (name.equals("rollback") && args == null) {
                    recordEnd(false);
                } else if (name.equals("prepareStatement") && result instanceof PreparedStatement statement) {
                    return watch(statement, (String) args[0]);
                } else if (name.equals("createStatement") && result instanceof Statement statement) {
                    return watch(statement);
                }
                return result;
            });
        }

        private static PreparedStatement watch(PreparedStatement statement, String sql) {
            int[] batched = {0};
            return proxy(PreparedStatement.class, (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("addBatch") && args == null) {
                    batched[0]++;
                } else if (name.equals("clearBatch")) {
                    batched[0] = 0;
                } else if (EXECUTE_BATCH.contains(name)) {
                    record(sql, SqlCall.Kind.BATCH, batched[0]);
                    batched[0] = 0;
                } else if (EXECUTE.contains(name) && args == null) {
                    record(sql, SqlCall.Kind.SINGLE, 1);
                }
                return call(statement, method, args);
            });
        }

        /** A plain Statement: the SQL is passed to execute() itself. */
        private static Statement watch(Statement statement) {
            List<String> batch = new ArrayList<>();
            return proxy(Statement.class, (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("addBatch") && args != null) {
                    batch.add((String) args[0]);
                } else if (EXECUTE_BATCH.contains(name) && !batch.isEmpty()) {
                    record(batch.getFirst(), SqlCall.Kind.BATCH, batch.size());
                    batch.clear();
                } else if (EXECUTE.contains(name) && args != null && args[0] instanceof String sql) {
                    record(sql, SqlCall.Kind.SINGLE, 1);
                }
                return call(statement, method, args);
            });
        }

        /** COPY does not go through a Statement at all: it is the driver's CopyManager. */
        private static PGConnection watchCopy(PGConnection connection) {
            return proxy(PGConnection.class, (proxy, method, args) -> {
                if (method.getName().equals("getCopyAPI")) {
                    return new RecordingCopyManager((BaseConnection) connection);
                }
                return call(connection, method, args);
            });
        }

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(SqlRecorder.class.getClassLoader(), new Class<?>[] {type}, handler));
        }

        private static Object call(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    /** Records a COPY when it ends, with the number of rows Postgres says it stored. */
    private static final class RecordingCopyManager extends CopyManager {

        RecordingCopyManager(BaseConnection connection) throws SQLException {
            super(connection);
        }

        @Override
        public CopyIn copyIn(String sql) throws SQLException {
            CopyIn copy = super.copyIn(sql);
            return RecordingDataSource.proxy(CopyIn.class, (proxy, method, args) -> {
                Object result = RecordingDataSource.call(copy, method, args);
                if (method.getName().equals("endCopy")) {
                    record(sql, SqlCall.Kind.COPY, (int) (long) (Long) result);
                }
                return result;
            });
        }

    }

    private SqlRecorder() {
    }
}
