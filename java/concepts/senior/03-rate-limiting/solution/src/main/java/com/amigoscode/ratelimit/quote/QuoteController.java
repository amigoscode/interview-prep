package com.amigoscode.ratelimit.quote;

import com.amigoscode.ratelimit.ratelimit.RateLimitFilter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/** The public API. Every request has already been through RateLimitFilter. */
@RestController
public class QuoteController {

    private final QuoteEngine engine;

    public QuoteController(QuoteEngine engine) {
        this.engine = engine;
    }

    @GetMapping("/api/quotes/{symbol}")
    public Quote quote(@PathVariable String symbol, @RequestAttribute(RateLimitFilter.CLIENT) String client) {
        return engine.quote(symbol, client);
    }
}
