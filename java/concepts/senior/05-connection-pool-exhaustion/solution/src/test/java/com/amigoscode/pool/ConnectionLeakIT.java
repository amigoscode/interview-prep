package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.core.read.ListAppender;
import com.amigoscode.pool.support.IntegrationTest;
import com.amigoscode.pool.support.Requests;
import com.amigoscode.pool.support.Requests.Reply;
import java.sql.Connection;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Task 5. A leaked connection never comes back, so each test gets a fresh application (and pool).
 */
@Tag("task5")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ConnectionLeakIT extends IntegrationTest {

    private static final String REJECTED_REPORT = "/api/reports/low-stock?below=100&limit=-1";

    @Test
    @DisplayName("Leak detection is on: a connection kept out of the pool for too long is logged with the stack trace of the method that took it")
    void leakDetectionNamesTheMethod() throws Exception {
        assertThat(dataSource.getLeakDetectionThreshold())
                .as("spring.datasource.hikari.leak-detection-threshold, in ms (0 means leak detection is off)")
                .isPositive();

        Logger leakLogger = (Logger) LoggerFactory.getLogger("com.zaxxer.hikari.pool.ProxyLeakTask");
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        leakLogger.addAppender(captured);
        leakLogger.setLevel(Level.WARN);
        leakLogger.setAdditive(false);
        Connection forgotten = takesAConnectionAndForgetsToCloseIt();
        try {
            await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50))
                    .until(() -> leakReportsNaming(captured.list, "takesAConnectionAndForgetsToCloseIt") > 0);
        } finally {
            forgotten.close();
            leakLogger.detachAppender(captured);
            leakLogger.setLevel(null);
            leakLogger.setAdditive(true);
        }
        ILoggingEvent event = captured.list.getFirst();
        assertThat(event.getFormattedMessage()).contains("Connection leak detection triggered");
        assertThat(event.getThrowableProxy().getMessage()).isEqualTo("Apparent connection leak detected");
    }

    @Test
    @DisplayName("10 low-stock reports that Postgres rejects answer 400, and every connection goes back to the pool")
    void rejectedReportsGiveTheirConnectionsBack() {
        List<Reply> replies = Requests.start(port, 10, "GET", i -> REJECTED_REPORT).finish();

        assertThat(Requests.unexpected(replies, 400)).isEmpty();
        assertThat(replies.getFirst().body()).contains("REPORT_REJECTED", "LIMIT must not be negative");
        assertThat(pool().getActiveConnections()).as("connections still out of the pool after the 10 reports (pool: " + poolState() + ")")
                .isZero();
    }

    @Test
    @DisplayName("After 10 rejected reports, /api/products still answers 20 of 20")
    void productsStillAnswerAfterRejectedReports() {
        Requests.start(port, 10, "GET", i -> REJECTED_REPORT).finish();

        List<Reply> products = Requests.start(port, 20, "GET", i -> "/api/products").finish();

        assertThat(Requests.unexpected(products, 200)).isEmpty();
    }

    /** Takes a connection and never closes it. The leak report must point here. */
    private Connection takesAConnectionAndForgetsToCloseIt() throws Exception {
        return dataSource.getConnection();
    }

    private static long leakReportsNaming(List<ILoggingEvent> events, String method) {
        return List.copyOf(events).stream()
                .map(ILoggingEvent::getThrowableProxy)
                .filter(proxy -> proxy != null && mentions(proxy, method))
                .count();
    }

    private static boolean mentions(IThrowableProxy proxy, String method) {
        return Arrays.stream(proxy.getStackTraceElementProxyArray())
                .map(StackTraceElementProxy::getStackTraceElement)
                .anyMatch(frame -> frame.getMethodName().equals(method));
    }
}
