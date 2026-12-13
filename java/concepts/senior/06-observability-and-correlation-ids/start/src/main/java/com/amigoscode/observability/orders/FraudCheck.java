package com.amigoscode.observability.orders;

import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** A (very) simple fraud check. OrderService runs it on a virtual thread. */
@Service
public class FraudCheck {

    private static final Logger log = LoggerFactory.getLogger(FraudCheck.class);

    public boolean passes(String userId, BigDecimal total) {
        log.info("Fraud check passed for {} ({})", userId, total);
        return true;
    }
}
