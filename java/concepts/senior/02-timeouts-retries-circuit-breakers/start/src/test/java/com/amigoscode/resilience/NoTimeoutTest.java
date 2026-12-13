package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.threads.ThreadReport;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Task 1. These tests pass on purpose, in start/ and in solution/: they pin down the facts behind
 * the outage. Plain Java, no Spring context: a RestClient with no timeouts against the fake provider.
 */
@Tag("task1")
class NoTimeoutTest {

    @Test
    @DisplayName("With no read timeout, a call to a provider that does not answer waits as long as the provider does, and the thread shows as RUNNABLE, in the socket read")
    void aCallWithNoTimeoutWaitsAsLongAsTheProvider() throws Exception {
        FakeProvider provider = new FakeProvider();
        try {
            provider.prices().hang();
            RestClient http = RestClient.builder()
                    .baseUrl(provider.baseUri().toString())
                    .requestFactory(new SimpleClientHttpRequestFactory())      // no timeouts set
                    .build();
            AtomicReference<Thread> caller = new AtomicReference<>();
            CompletableFuture<String> call = CompletableFuture.supplyAsync(() -> {
                caller.set(Thread.currentThread());
                return http.get().uri("/prices/sku-1").retrieve().body(String.class);
            }, runnable -> Thread.ofPlatform().daemon().start(runnable));

            await().atMost(Duration.ofSeconds(8)).until(() -> provider.prices().inProgress() == 1);
            await().atMost(Duration.ofSeconds(8)).until(
                    () -> ThreadReport.of(caller.get()).activity() == ThreadReport.Activity.PROVIDER_READ);

            ThreadReport.Line line = ThreadReport.of(caller.get());
            assertThat(line.state()).as("the state a thread dump shows for the waiting thread").isEqualTo(Thread.State.RUNNABLE);
            assertThat(call).as("the call, while the provider holds it").isNotDone();

            provider.releaseAll();
            assertThat(call.get()).as("the answer, once the provider answers").contains("2499");
        } finally {
            provider.destroy();
        }
    }

    @Test
    @DisplayName("Spring Boot sets no timeouts by default: HttpClientSettings.defaults() has no connect and no read timeout")
    void bootHasNoDefaultTimeouts() {
        HttpClientSettings defaults = HttpClientSettings.defaults();

        assertThat(defaults.connectTimeout()).as("default connect timeout").isNull();
        assertThat(defaults.readTimeout()).as("default read timeout").isNull();
    }
}
