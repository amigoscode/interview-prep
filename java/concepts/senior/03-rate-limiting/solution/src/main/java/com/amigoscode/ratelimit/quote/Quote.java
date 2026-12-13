package com.amigoscode.ratelimit.quote;

import java.math.BigDecimal;

/** What GET /api/quotes/{symbol} returns. */
public record Quote(String symbol, BigDecimal price) {
}
