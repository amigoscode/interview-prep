package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.money.RateTable;
import com.amigoscode.virtualthreads.support.OnPlatformThreads;
import com.amigoscode.virtualthreads.support.Searches;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7. Why the ThreadLocal looked fine for years: pooled threads are reused. Passes from the start. */
@Tag("task7")
class RateTableOnPlatformThreadsIT extends OnPlatformThreads {

    @Test
    @DisplayName("ThreadLocal: on a pool of 20 platform threads, 50 searches build the rate table at most 20 times (why it looked fine)")
    void builtAtMostOncePerPooledThread() {
        int before = RateTable.timesBuilt();

        List<Searches.Reply> replies = Searches.start(port, 50).finish();

        assertThat(Searches.failures(replies)).as("failed searches").isEmpty();
        assertThat(RateTable.timesBuilt() - before).as("rate tables built by 50 searches on 20 pooled threads").isLessThanOrEqualTo(20);
    }
}
