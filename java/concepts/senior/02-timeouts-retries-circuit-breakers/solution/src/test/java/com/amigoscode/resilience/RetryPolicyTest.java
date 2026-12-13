package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.checkout.PaymentClient;
import com.amigoscode.resilience.pricing.PricingClient;
import com.amigoscode.resilience.provider.ProviderRejectedException;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.provider.ProviderUnavailableException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.resilience.annotation.Retryable;

/** Task 3. Unit test: plain Java, no Spring. It reads the @Retryable settings with reflection. */
@Tag("task3")
class RetryPolicyTest {

    @Test
    @DisplayName("Retries: PricingClient.price and PaymentClient.charge retry only timeouts and unavailable, at most 3 attempts, with a growing, jittered delay")
    void retriesBackOffWithJitter() {
        for (Method method : List.of(method(PricingClient.class, "price"), method(PaymentClient.class, "charge"))) {
            String name = method.getDeclaringClass().getSimpleName() + "." + method.getName();
            Retryable retry = method.getAnnotation(Retryable.class);
            assertThat(retry).as("@Retryable on %s", name).isNotNull();
            List<Class<? extends Throwable>> includes = Arrays.asList(retry.includes());
            assertThat(includes).as("what %s retries (includes)", name)
                    .contains(ProviderTimeoutException.class, ProviderUnavailableException.class)
                    .doesNotContain(ProviderRejectedException.class, RuntimeException.class, Exception.class);
            assertThat(retry.maxRetries()).as("maxRetries on %s: 2 retries = 3 attempts in all", name).isBetween(1L, 2L);
            assertThat(retry.delay()).as("delay before the first retry on %s, in ms", name).isPositive();
            assertThat(retry.multiplier()).as("multiplier on %s: each delay longer than the last", name).isGreaterThan(1.0);
            assertThat(retry.jitter()).as("jitter on %s: callers that failed together must not retry together", name).isPositive();
        }
    }

    private static Method method(Class<?> type, String name) {
        return Arrays.stream(type.getDeclaredMethods()).filter(method -> method.getName().equals(name)).findFirst().orElseThrow();
    }
}
