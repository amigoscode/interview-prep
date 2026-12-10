package com.foodtakeway.order.domain;

import java.math.BigDecimal;

/** Works out what the customer pays. One implementation today; a strategy so more can follow. */
public interface DiscountPolicy {

    BigDecimal apply(BigDecimal amount);
}
