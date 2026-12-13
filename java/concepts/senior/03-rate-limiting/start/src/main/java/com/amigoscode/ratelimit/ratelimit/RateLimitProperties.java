package com.amigoscode.ratelimit.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Everything under ratelimit.* in application.properties. */
@ConfigurationProperties("ratelimit")
public record RateLimitProperties(
        Strategy strategy,
        FailureMode onRedisFailure,
        Map<String, String> apiKeys,
        Duration window,
        Map<String, Integer> plans,
        int anonymousLimit,
        List<String> trustedProxies) {

    public RateLimitProperties {
        apiKeys = apiKeys == null ? Map.of() : Map.copyOf(apiKeys);
        plans = plans == null ? Map.of() : Map.copyOf(plans);
        trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
    }
}
