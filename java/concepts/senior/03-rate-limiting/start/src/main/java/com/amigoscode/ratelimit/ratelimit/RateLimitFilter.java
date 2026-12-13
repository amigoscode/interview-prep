package com.amigoscode.ratelimit.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before every /api/** request: who is calling, which policy applies, and is there room for
 * one more request? Answers 429 when there is not. Tasks 5 and 6 change this class.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    /** The request attribute that tells the controller who is calling. */
    public static final String CLIENT = "ratelimit.client";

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
            // Written when there was only one plan.
            policy = plans.policyFor("free");
            subject = apiKey;
            client = apiKey;
        } else {
            // No API key, so limit per client address.
            policy = plans.anonymous();
            subject = "ip:" + clientAddress.of(request);
            client = "anonymous";
        }

        Decision decision = limiter.tryAcquire(subject, policy);

        if (!decision.allowed()) {
            stats.record(client, "rejected");
            response.setStatus(429);
            response.setContentType("text/plain");
            response.getWriter().write("Too many requests");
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
