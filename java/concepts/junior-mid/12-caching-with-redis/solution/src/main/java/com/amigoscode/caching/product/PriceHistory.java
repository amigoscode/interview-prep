package com.amigoscode.caching.product;

import java.math.BigDecimal;

/** Writes down every price change. Called inside the transaction that changes the price. */
public interface PriceHistory {

    void record(long productId, BigDecimal oldPrice, BigDecimal newPrice);
}
