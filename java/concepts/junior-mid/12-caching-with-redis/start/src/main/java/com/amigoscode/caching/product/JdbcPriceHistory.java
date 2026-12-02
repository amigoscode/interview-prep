package com.amigoscode.caching.product;

import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcPriceHistory implements PriceHistory {

    private final JdbcTemplate jdbc;

    public JdbcPriceHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(long productId, BigDecimal oldPrice, BigDecimal newPrice) {
        jdbc.update("insert into price_change (product_id, old_price, new_price) values (?, ?, ?)",
                productId, oldPrice, newPrice);
    }
}
