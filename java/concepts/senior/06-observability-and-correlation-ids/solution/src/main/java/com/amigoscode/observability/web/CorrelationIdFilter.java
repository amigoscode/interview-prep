package com.amigoscode.observability.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an id, and makes every log line written for that request carry it.
 *
 * The id comes from the caller's X-Request-Id header (a gateway, another service, a support
 * engineer replaying a request), or is generated here. It goes into the MDC, where the log pattern
 * and the JSON log format pick it up, and back to the caller in the response header, so a customer
 * can quote it in a support ticket.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";

    /** Letters, digits, dot, dash and underscore, at most 64 of them. Anything else is not trusted. */
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = idFor(request.getHeader(HEADER));
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);     // before the chain: once the body is written, headers are gone
        try {
            chain.doFilter(request, response);
        } finally {
            // Tomcat reuses its threads. Without this, the next request on this thread logs with our id.
            MDC.remove(MDC_KEY);
        }
    }

    /**
     * A caller's id is used as it is, unless it could do harm in a log line: a newline would let
     * a caller write fake log lines (log injection), and a 10 KB header would end up in every line.
     */
    static String idFor(String incoming) {
        if (incoming != null && SAFE.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
