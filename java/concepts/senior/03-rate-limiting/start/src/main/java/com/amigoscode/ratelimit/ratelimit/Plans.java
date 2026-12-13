package com.amigoscode.ratelimit.ratelimit;

import java.util.Optional;
import org.springframework.stereotype.Component;

/** Which plan an API key is on, and what each plan allows. */
@Component
public class Plans {

    private final RateLimitProperties properties;

    public Plans(RateLimitProperties properties) {
        this.properties = properties;
    }

    /** The plan of a known API key ("free", "pro"), or empty for a key nobody issued. */
    public Optional<String> planOf(String apiKey) {
        return Optional.ofNullable(properties.apiKeys().get(apiKey));
    }

    public Policy policyFor(String plan) {
        Integer limit = properties.plans().get(plan);
        if (limit == null) {
            throw new IllegalStateException("No limit configured for plan " + plan + " (ratelimit.plans." + plan + ")");
        }
        return new Policy(plan, limit, properties.window());
    }

    /** Requests without an API key: a small allowance per client address. */
    public Policy anonymous() {
        return new Policy("anonymous", properties.anonymousLimit(), properties.window());
    }
}
