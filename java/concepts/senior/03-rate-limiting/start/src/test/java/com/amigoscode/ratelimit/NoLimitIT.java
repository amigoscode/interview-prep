package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.ratelimit.support.Api;
import com.amigoscode.ratelimit.support.HttpTest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Task 1. These pass on purpose: they pin down what happens when nothing limits anybody. */
@Tag("task1")
@TestPropertySource(properties = {"ratelimit.strategy=none", "ratelimit.backend.workers=4"})
class NoLimitIT extends HttpTest {

    @Test
    @DisplayName("No limit: one key sends 150 requests at once and all 150 are served (this documents the problem)")
    void oneKeyGetsEverything() {
        List<Api.Response> responses = api.flood("key-a", 150);

        assertThat(Api.count(responses, 200)).as("served").isEqualTo(150);
        assertThat(Api.count(responses, 429)).as("rejected with 429").isZero();
    }

    @Test
    @DisplayName("No limit: another customer's single request waits until all 150 of the flood have been served (this documents the problem)")
    void everyoneElseQueuesBehindTheFlood() {
        source.holdUntilReleased();

        List<CompletableFuture<Api.Response>> flood = api.startFlood("key-a", 150);
        // 4 workers are busy with key A's first requests, the other 146 wait in line.
        await().atMost(Duration.ofSeconds(20)).until(() -> engine.waiting() == 146);

        CompletableFuture<Api.Response> customerB = CompletableFuture.supplyAsync(() -> api.quote("key-b"));
        await().atMost(Duration.ofSeconds(20)).until(() -> engine.waiting() == 147);

        source.release();
        flood.forEach(CompletableFuture::join);
        assertThat(customerB.join().status()).as("key B's status").isEqualTo(200);

        List<String> order = source.servedInOrder();
        assertThat(order).as("requests served").hasSize(151);
        assertThat(order.indexOf("key-b")).as("key B's place in the queue (0 = first)").isEqualTo(150);
    }
}
