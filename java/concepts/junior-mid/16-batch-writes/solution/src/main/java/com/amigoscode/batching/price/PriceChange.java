package com.amigoscode.batching.price;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * One line of the price history. The id is a UUID made in Java, so the database is not asked for
 * one.
 *
 * <p>Spring Data's save() decides between persist (INSERT) and merge (SELECT, then INSERT or
 * UPDATE) by asking isNew(). By default "new" means "the id is null", and this id is never null.
 * Implementing Persistable answers the question properly: new until it has been saved or loaded.
 */
@Entity
@Table(name = "price_change")
public class PriceChange implements Persistable<UUID> {

    @Id
    private UUID id;

    private String sku;

    private BigDecimal price;

    private Instant changedAt;

    @Transient
    private boolean isNew = true;

    protected PriceChange() {
    }

    public PriceChange(String sku, BigDecimal price, Instant changedAt) {
        this.id = UUID.randomUUID();
        this.sku = sku;
        this.price = price;
        this.changedAt = changedAt;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    /** Once it is in the database, the next save() must be a merge (an UPDATE), not a second INSERT. */
    @PostPersist
    @PostLoad
    void markNotNew() {
        isNew = false;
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
