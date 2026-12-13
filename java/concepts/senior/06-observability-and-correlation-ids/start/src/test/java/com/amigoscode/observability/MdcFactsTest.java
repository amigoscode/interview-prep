package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/**
 * Task 1. Two facts about the MDC that every later task depends on. They pass from the start: they
 * document how the MDC works, so no fix will ever change them.
 */
@Tag("task1")
class MdcFactsTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("The MDC is per thread: a value put on one thread is not there on another thread")
    void theMdcIsPerThread() throws Exception {
        MDC.put("requestId", "req-1");
        String[] seenOnAnotherThread = new String[1];

        Thread other = Thread.ofPlatform().start(() -> seenOnAnotherThread[0] = MDC.get("requestId"));
        other.join();

        assertThat(MDC.get("requestId")).isEqualTo("req-1");
        assertThat(seenOnAnotherThread[0]).isNull();
    }

    @Test
    @DisplayName("A pool thread keeps an MDC value nobody removed: the next task on that thread sees the old request id")
    void aPoolThreadKeepsWhatNobodyRemoved() throws Exception {
        try (ExecutorService oneThread = Executors.newSingleThreadExecutor()) {
            oneThread.submit(() -> MDC.put("requestId", "req-from-an-earlier-request")).get();

            String seenByTheNextTask = oneThread.submit(() -> MDC.get("requestId")).get();

            assertThat(seenByTheNextTask).isEqualTo("req-from-an-earlier-request");
        }
    }
}
