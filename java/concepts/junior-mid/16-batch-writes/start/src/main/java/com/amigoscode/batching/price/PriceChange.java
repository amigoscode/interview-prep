package com.amigoscode.batching.price;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of the price history. The id is a UUID made in Java, so the database is not asked for
 * one.
 *
 * <p>TODO Task 7: saving 1,000 of these sends 1,000 SELECTs nobody wrote. Find out who sends them
 * and why, and make save() INSERT a new price change straight away.
 */
@Entity
@Table(name = "price_change")
public class PriceChange {

    @Id
    private UUID id;

    private String sku;

    private BigDecimal price;

    private Instant changedAt;

    protected PriceChange() {
    }

    public PriceChange(String sku, BigDecimal price, Instant changedAt) {
        this.id = UUID.randomUUID();
        this.sku = sku;
        this.price = price;
        this.changedAt = changedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public Instant getChangedAt() {
        return changedAt;
    }
}
