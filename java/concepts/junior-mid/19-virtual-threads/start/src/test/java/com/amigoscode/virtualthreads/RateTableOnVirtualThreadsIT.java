package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.money.RateTable;
import com.amigoscode.virtualthreads.support.OnVirtualThreads;
import com.amigoscode.virtualthreads.support.Searches;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7. Every search converts the airline's price with the rate table. How often is it built? */
@Tag("task7")
class RateTableOnVirtualThreadsIT extends OnVirtualThreads {

    @Test
    @DisplayName("ThreadLocal: 20 searches on virtual threads build the rate table at most once, not once per request")
    void builtAtMostOnce() {
        int before = RateTable.timesBuilt();

        for (int i = 0; i < 20; i++) {
            assertThat(Searches.send(port, Searches.SEARCH, Duration.ofSeconds(30)).status()).isEqualTo(200);
        }

        int built = RateTable.timesBuilt() - before;
        assertThat(built)
                .withFailMessage("20 searches built the rate table %d times (%,d KB). Each virtual thread serves one request,"
                        + " so a ThreadLocal is never reused.", built, built * RateTable.BYTES / 1024)
                .isLessThanOrEqualTo(1);
    }
}
