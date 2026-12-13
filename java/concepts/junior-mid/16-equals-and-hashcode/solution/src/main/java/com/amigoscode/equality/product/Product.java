package com.amigoscode.equality.product;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.annotations.NaturalId;

/** A product in the catalogue. Its SKU is unique and never changes. */
@Entity
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Task 7: the business key. Unique in the database, known before the row is inserted, and never
    // changed. @NaturalId tells Hibernate the same thing: it refuses to update an immutable natural id.
    @NaturalId
    @Column(nullable = false, unique = true, updatable = false)
    private String sku;

    private String name;

    private BigDecimal price;

    private int stock;

    @ManyToMany
    @JoinTable(name = "product_tag",
            joinColumns = @JoinColumn(name = "product_id"),
            inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<Tag> tags = new HashSet<>();

    protected Product() {
    }

    public Product(String sku, String name, BigDecimal price, int stock) {
        this.sku = sku;
        this.name = name;
        this.price = price;
        this.stock = stock;
    }

    public Long getId() {
        return id;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getStock() {
        return stock;
    }

    public Set<Tag> getTags() {
        return tags;
    }

    public void rename(String name) {
        this.name = name;
    }

    public void changePrice(BigDecimal price) {
        this.price = price;
    }

    // Task 7: equal when the SKU is equal, and nothing else.
    //  - instanceof, not getClass(): a Hibernate proxy is a subclass of Product, so
    //    getClass() == other.getClass() is false for the same row.
    //  - other.getSku(), not other.sku: on a proxy the fields are never filled in. Only the getter
    //    goes through to the loaded row.
    //  - no tags, no price, no name: hashCode never touches a lazy collection (no extra query, no
    //    LazyInitializationException) and never changes while the product sits in a HashSet.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Product other)) {
            return false;
        }
        return sku.equals(other.getSku());
    }

    @Override
    public int hashCode() {
        return sku.hashCode();
    }

    @Override
    public String toString() {
        return sku;
    }
}
