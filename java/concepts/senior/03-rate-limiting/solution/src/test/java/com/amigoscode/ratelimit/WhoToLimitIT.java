package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.support.Api;
import com.amigoscode.ratelimit.support.HttpTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Task 6. Who is limited, and by how much. No trusted proxies: the test talks to the app directly. */
@Tag("task6")
@TestPropertySource(properties = {"ratelimit.strategy=token-bucket", "ratelimit.trusted-proxies="})
class WhoToLimitIT extends HttpTest {

    @Test
    @DisplayName("No API key: limited to 10 per client address, and a made-up X-Forwarded-For on every request does not buy a new allowance")
    void spoofedForwardedForIsIgnored() {
        List<Api.Response> responses = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            responses.add(api.quote(null, "X-Forwarded-For", "198.51.100." + i));
        }

        assertThat(Api.count(responses, 200)).as("served").isEqualTo(10);
        assertThat(Api.count(responses, 429)).as("rejected with 429").isEqualTo(20);
    }

    @Test
    @DisplayName("Plans: a pro key gets its 1000 per minute (150 of 150 served) while a free key gets 100 of 150")
    void eachPlanGetsItsOwnLimit() {
        List<Api.Response> pro = api.flood("key-c", 150);
        List<Api.Response> free = api.flood("key-a", 150);

        assertThat(Api.count(pro, 200)).as("pro key served").isEqualTo(150);
        assertThat(Api.count(free, 200)).as("free key served").isEqualTo(100);
        assertThat(pro.getFirst().header("RateLimit-Policy")).as("RateLimit-Policy for the pro key").isEqualTo("\"pro\";q=1000;w=60");
    }
}
