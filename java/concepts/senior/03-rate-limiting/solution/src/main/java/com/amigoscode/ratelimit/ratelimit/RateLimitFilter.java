package com.amigoscode.ratelimit.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before every /api/** request: who is calling, which policy applies, and is there room for
 * one more request? Answers 429 when there is not.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    /** The request attribute that tells the controller who is calling. */
    public static final String CLIENT = "ratelimit.client";

    static final String QUOTA_EXCEEDED = "https://iana.org/assignments/http-problem-types#quota-exceeded";

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final RateLimiter limiter;
    private final Plans plans;
    private final ClientAddress clientAddress;
    private final RequestStats stats;
    private final RateLimitProperties properties;

    public RateLimitFilter(RateLimiter limiter, Plans plans, ClientAddress clientAddress,
                           RequestStats stats, RateLimitProperties properties) {
        this.limiter = limiter;
        this.plans = plans;
        this.clientAddress = clientAddress;
        this.stats = stats;
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String apiKey = request.getHeader("X-API-Key");
        String subject;
        String client;
        Policy policy;
        if (apiKey != null) {
            Optional<String> plan = plans.planOf(apiKey);
            if (plan.isEmpty()) {
                problem(response, 401, "about:blank", "Unknown API key", "Send a valid key in the X-API-Key header.", "");
                return;
            }
            // Task 6: the limit depends on the plan the key is on.
            policy = plans.policyFor(plan.get());
            subject = apiKey;
            client = apiKey;
        } else {
            // Task 6: no API key, so limit per client address, worked out without trusting a header
            // that anybody can set.
            policy = plans.anonymous();
            subject = "ip:" + clientAddress.of(request);
            client = "anonymous";
        }

        Decision decision;
        try {
            decision = limiter.tryAcquire(subject, policy);
        } catch (DataAccessException e) {
            // Task 6: Redis is down or too slow. Decide on purpose instead of answering 500.
            if (properties.onRedisFailure() == FailureMode.OPEN) {
                log.warn("Rate limiter unavailable, failing open: serving {} without a limit ({})", client, e.getMessage());
                stats.record(client, "failedOpen");
                request.setAttribute(CLIENT, client);
                chain.doFilter(request, response);
            } else {
                log.warn("Rate limiter unavailable, failing closed: refusing {} ({})", client, e.getMessage());
                stats.record(client, "failedClosed");
                response.setHeader("Retry-After", "1");
                problem(response, 503, "about:blank", "Rate limiter unavailable",
                        "Requests are refused while the rate limiter cannot be reached. Try again shortly.", "");
            }
            return;
        }

        // Task 5: tell every client where it stands, in the fields of the IETF RateLimit draft.
        if (decision.remaining() >= 0) {
            long window = policy.window().toSeconds();
            response.setHeader("RateLimit-Policy", "\"" + policy.name() + "\";q=" + policy.limit() + ";w=" + window);
            response.setHeader("RateLimit", "\"" + policy.name() + "\";a=" + decision.remaining()
                    + ";w=" + Math.max(1, decision.windowSeconds()));
        }

        if (!decision.allowed()) {
            stats.record(client, "rejected");
            // Task 5: 429, when to come back, and a body a program can read.
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            problem(response, 429, QUOTA_EXCEEDED,
                    "Request cannot be satisfied as assigned quota has been exceeded",
                    "The " + policy.name() + " plan allows " + policy.limit() + " requests per "
                            + policy.window().toSeconds() + " seconds. Retry after "
                            + decision.retryAfterSeconds() + " seconds.",
                    ",\"violated-policies\":[\"" + policy.name() + "\"]");
            return;
        }

        stats.record(client, "served");
        request.setAttribute(CLIENT, client);
        chain.doFilter(request, response);
    }

    private static void problem(HttpServletResponse response, int status, String type, String title,
                                String detail, String extraMembers) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"" + type + "\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"" + extraMembers + "}");
    }
}
