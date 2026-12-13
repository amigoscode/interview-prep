package com.amigoscode.ratelimit.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;

/**
 * Works out the address of the client behind a request, for limiting requests that have no API key.
 *
 * X-Forwarded-For is a plain request header: anybody can send one with any value. It only means
 * something when the request came from a proxy you run, which appends the address it saw. So: trust
 * it only when the direct peer is one of your proxies, and read it from the right, skipping your own
 * proxies. The left-most value is whatever the client wanted to put there.
 */
public final class ClientAddress {

    private final Set<String> trustedProxies;

    public ClientAddress(List<String> trustedProxies) {
        this.trustedProxies = Set.copyOf(trustedProxies);
    }

    public String of(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (!trustedProxies.contains(peer) || forwardedFor == null || forwardedFor.isBlank()) {
            return peer;
        }
        String[] hops = forwardedFor.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = hops[i].strip();
            if (!hop.isEmpty() && !trustedProxies.contains(hop)) {
                return hop;
            }
        }
        return peer;
    }
}
